// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.pix;

import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import br.com.ebc.core.ledger.LancamentoContabil;
import br.com.ebc.core.ledger.LancamentoContabilRepository;
import br.com.ebc.core.ledger.LancamentoContabilService;
import br.com.ebc.core.ledger.OutboxEventService;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import br.com.ebc.pix.engine.PixMedRefundNotificationOrchestrator;
import br.com.ebc.pix.engine.PixMedRefundNotificationOrchestrator.RefundNotificationEvent;
import br.com.ebc.pix.engine.PixMedRefundProcessor;
import br.com.ebc.pix.engine.PixMedRefundProcessor.RefundCommand;
import br.com.ebc.pix.engine.PixMedRefundProcessor.RefundReason;
import br.com.ebc.pix.engine.PixMedRefundProcessor.RefundRequest;
import br.com.ebc.pix.engine.PixMedRefundProcessor.RefundStatus;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class PixDevolucaoService {

    private static final String TIPO_DEVOLUCAO = "PIX_DEVOLUCAO";
    private static final String EVENTO_DEVOLUCAO = "PIX_MED_REFUND_STATUS_V1";
    private static final String CONTA_ATIVA = "ATIVA";
    private static final ZoneId FUSO_BRASIL = ZoneId.of("America/Sao_Paulo");
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final Pattern IDENTIFICADOR_PATTERN =
            Pattern.compile("[A-Za-z0-9._:-]{1,100}");

    private final ClienteRepository clienteRepository;
    private final ContaRepository contaRepository;
    private final TransacaoRepository transacaoRepository;
    private final PixDevolucaoRepository devolucaoRepository;
    private final PixDevolucaoIdempotenciaService idempotenciaService;
    private final LancamentoContabilService lancamentoContabilService;
    private final LancamentoContabilRepository lancamentoRepository;
    private final OutboxEventService outboxEventService;
    private final PixMedRefundProcessor refundProcessor;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public PixDevolucaoService(
            ClienteRepository clienteRepository,
            ContaRepository contaRepository,
            TransacaoRepository transacaoRepository,
            PixDevolucaoRepository devolucaoRepository,
            PixDevolucaoIdempotenciaService idempotenciaService,
            LancamentoContabilService lancamentoContabilService,
            LancamentoContabilRepository lancamentoRepository,
            OutboxEventService outboxEventService,
            PixMedRefundProcessor refundProcessor,
            ObjectMapper objectMapper) {
        this(
                clienteRepository,
                contaRepository,
                transacaoRepository,
                devolucaoRepository,
                idempotenciaService,
                lancamentoContabilService,
                lancamentoRepository,
                outboxEventService,
                refundProcessor,
                objectMapper,
                Clock.system(FUSO_BRASIL));
    }

    PixDevolucaoService(
            ClienteRepository clienteRepository,
            ContaRepository contaRepository,
            TransacaoRepository transacaoRepository,
            PixDevolucaoRepository devolucaoRepository,
            PixDevolucaoIdempotenciaService idempotenciaService,
            LancamentoContabilService lancamentoContabilService,
            LancamentoContabilRepository lancamentoRepository,
            OutboxEventService outboxEventService,
            PixMedRefundProcessor refundProcessor,
            ObjectMapper objectMapper,
            Clock clock) {
        this.clienteRepository = Objects.requireNonNull(clienteRepository);
        this.contaRepository = Objects.requireNonNull(contaRepository);
        this.transacaoRepository = Objects.requireNonNull(transacaoRepository);
        this.devolucaoRepository = Objects.requireNonNull(devolucaoRepository);
        this.idempotenciaService = Objects.requireNonNull(idempotenciaService);
        this.lancamentoContabilService = Objects.requireNonNull(lancamentoContabilService);
        this.lancamentoRepository = Objects.requireNonNull(lancamentoRepository);
        this.outboxEventService = Objects.requireNonNull(outboxEventService);
        this.refundProcessor = Objects.requireNonNull(refundProcessor);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.clock = Objects.requireNonNull(clock);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public PixDevolucaoResponse devolver(
            String emailTitular,
            PixDevolucaoRequest request,
            UUID chaveIdempotencia) {
        ValidatedRequest validated = validarSolicitacao(request, chaveIdempotencia);
        Cliente titular = localizarTitular(emailTitular);
        Transacao original = transacaoRepository
                .buscarPixConcluidoParaDevolucao(validated.originalEndToEndId())
                .orElseThrow(() -> new BusinessException(
                        "A transação PIX original não foi encontrada ou não está concluída."));
        validarTransacaoOriginal(original);
        Conta recebedorOriginal = contaRepository.findById(original.getContaDestinoId())
                .orElseThrow(() -> new BusinessException(
                        "A conta recebedora da transação original não foi encontrada."));
        validarTitularRecebedor(titular, recebedorOriginal);

        String fingerprint = fingerprint(titular.getId(), validated);
        PixDevolucaoIdempotenciaService.Reservation reservation =
                idempotenciaService.reservar(
                        chaveIdempotencia,
                        validated.refundId(),
                        original.getId(),
                        titular.getId(),
                        validated.valor(),
                        validated.motivo().name(),
                        fingerprint);
        PixDevolucao devolucao = reservation.devolucao();
        validarReserva(devolucao, original, titular, fingerprint);
        if (!reservation.criada()) {
            return resposta(original, devolucao);
        }

        RefundCommand command = prepararComando(original, validated);
        List<Conta> contas = bloquearContas(original);
        Conta pagadorDevolucao = contaPorId(contas, original.getContaDestinoId());
        Conta recebedorDevolucao = contaPorId(contas, original.getContaOrigemId());
        validarContasDevolucao(titular, pagadorDevolucao, recebedorDevolucao);

        BigDecimal saldoPagador = saldoMonetario(pagadorDevolucao);
        if (saldoPagador.compareTo(validated.valor()) < 0) {
            throw new BusinessException(
                    "Saldo insuficiente na conta recebedora original para a devolução.");
        }
        pagadorDevolucao.setSaldo(saldoPagador.subtract(validated.valor()));
        recebedorDevolucao.setSaldo(
                saldoMonetario(recebedorDevolucao).add(validated.valor()));
        contaRepository.saveAll(List.of(pagadorDevolucao, recebedorDevolucao));

        Transacao transacaoDevolucao = criarTransacaoDevolucao(
                pagadorDevolucao,
                recebedorDevolucao,
                validated);
        Transacao salva = transacaoRepository.save(transacaoDevolucao);
        if (salva == null || salva.getId() == null) {
            throw new IllegalStateException(
                    "A transação de devolução não foi persistida.");
        }
        lancamentoContabilService.registrarTransferencia(
                salva,
                pagadorDevolucao,
                recebedorDevolucao,
                validated.valor());

        devolucao.setTransacaoDevolucaoId(salva.getId());
        devolucao.setStatus(PixDevolucao.CONCLUIDA);
        devolucaoRepository.save(devolucao);
        publicarEvento(command, salva, titular);
        return resposta(original, devolucao);
    }

    @Transactional(
            readOnly = true,
            isolation = Isolation.REPEATABLE_READ)
    public PixDevolucaoHistorico consultarHistorico(
            String emailTitular,
            String originalEndToEndId,
            int pagina,
            int tamanhoPagina) {
        if (pagina < 0 || tamanhoPagina < 1 || tamanhoPagina > 100) {
            throw new BusinessException("A paginação do histórico de devoluções é inválida.");
        }
        String endToEndId = identificador(
                originalEndToEndId,
                "O EndToEndId original");
        Cliente titular = localizarTitular(emailTitular);
        Transacao original = transacaoRepository
                .findByNossoNumeroAndTipoAndStatus(
                        endToEndId,
                        "PIX",
                        "CONCLUIDA")
                .orElseThrow(() -> new BusinessException(
                        "A transação PIX original não foi encontrada ou não está concluída."));
        validarTransacaoOriginal(original);
        BigDecimal valorOriginal = valorPositivo(original.getValor());
        Conta recebedorOriginal = contaRepository.findById(original.getContaDestinoId())
                .orElseThrow(() -> new BusinessException(
                        "A conta recebedora da transação original não foi encontrada."));
        if (!Objects.equals(titular.getId(), recebedorOriginal.getClienteId())) {
            throw new BusinessException(
                    "A transação PIX original não foi encontrada ou não está concluída.");
        }

        Page<PixDevolucao> registros = devolucaoRepository
                .findByTransacaoOriginalIdAndClienteIdOrderByCriadoEmDescIdDesc(
                        original.getId(),
                        titular.getId(),
                        PageRequest.of(pagina, tamanhoPagina));
        List<Long> transacaoIds = registros.getContent().stream()
                .map(PixDevolucao::getTransacaoDevolucaoId)
                .filter(Objects::nonNull)
                .toList();
        Map<Long, Transacao> transacoesDevolucao = transacaoIds.isEmpty()
                ? Map.of()
                : transacaoRepository.findByIdIn(transacaoIds).stream()
                        .collect(Collectors.toMap(
                                Transacao::getId,
                                transacao -> transacao,
                                (first, ignored) -> first));
        List<LancamentoContabil> lancamentos = transacaoIds.isEmpty()
                ? List.of()
                : lancamentoRepository.findByTransacaoIdInOrderByTransacaoIdAscIdAsc(
                        transacaoIds);
        Map<Long, List<LancamentoContabil>> lancamentosPorTransacao =
                lancamentos.stream().collect(Collectors.groupingBy(
                        LancamentoContabil::getTransacaoId));
        List<PixDevolucaoHistorico.Devolucao> devolucoes =
                registros.getContent().stream()
                        .map(registro -> historicoDevolucao(
                                registro,
                                original,
                                transacoesDevolucao,
                                lancamentosPorTransacao))
                        .toList();
        BigDecimal valorDevolvido = devolucaoRepository
                .totalConcluidoPorTransacaoOriginalECliente(
                        original.getId(),
                        titular.getId());
        if (valorDevolvido == null) {
            valorDevolvido = ZERO;
        }
        BigDecimal saldoDevolvivel = valorOriginal.subtract(valorDevolvido);

        return new PixDevolucaoHistorico(
                endToEndId,
                original.getId(),
                valorOriginal,
                valorDevolvido,
                saldoDevolvivel,
                saldoDevolvivel.signum() < 0,
                registros.getTotalElements(),
                pagina,
                tamanhoPagina,
                devolucoes);
    }

    private PixDevolucaoHistorico.Devolucao historicoDevolucao(
            PixDevolucao registro,
            Transacao original,
            Map<Long, Transacao> transacoes,
            Map<Long, List<LancamentoContabil>> lancamentos) {
        Long transacaoId = registro.getTransacaoDevolucaoId();
        Boolean reconciliada = null;
        if (PixDevolucao.CONCLUIDA.equals(registro.getStatus())) {
            Transacao transacao = transacoes.get(transacaoId);
            reconciliada = transacao != null
                    && transacaoDevolucaoCorresponde(registro, original, transacao)
                    && lancamentosDevolucaoConciliados(
                            transacao,
                            original,
                            lancamentos.getOrDefault(transacaoId, List.of()));
        }
        return new PixDevolucaoHistorico.Devolucao(
                registro.getRefundId(),
                registro.getValor(),
                registro.getMotivo(),
                registro.getStatus(),
                registro.getCriadoEm(),
                transacaoId,
                reconciliada);
    }

    private boolean transacaoDevolucaoCorresponde(
            PixDevolucao registro,
            Transacao original,
            Transacao devolucao) {
        return devolucao.getId() != null
                && Objects.equals(registro.getTransacaoDevolucaoId(), devolucao.getId())
                && TIPO_DEVOLUCAO.equals(devolucao.getTipo())
                && "CONCLUIDA".equals(devolucao.getStatus())
                && devolucao.getValor() != null
                && devolucao.getValor().compareTo(registro.getValor()) == 0
                && Objects.equals(
                        original.getContaDestinoId(),
                        devolucao.getContaOrigemId())
                && Objects.equals(
                        original.getContaOrigemId(),
                        devolucao.getContaDestinoId());
    }

    private boolean lancamentosDevolucaoConciliados(
            Transacao devolucao,
            Transacao original,
            List<LancamentoContabil> lancamentos) {
        if (lancamentos.size() != 2) {
            return false;
        }
        boolean debitoPagador = false;
        boolean creditoRecebedor = false;
        for (LancamentoContabil lancamento : lancamentos) {
            if (!Objects.equals(devolucao.getId(), lancamento.getTransacaoId())
                    || lancamento.getValor() == null
                    || lancamento.getValor().compareTo(devolucao.getValor()) != 0
                    || lancamento.getContaContabil() != null) {
                return false;
            }
            if ("DEBITO".equals(lancamento.getLado())
                    && Objects.equals(
                            original.getContaDestinoId(),
                            lancamento.getContaId())) {
                debitoPagador = true;
            } else if ("CREDITO".equals(lancamento.getLado())
                    && Objects.equals(
                            original.getContaOrigemId(),
                            lancamento.getContaId())) {
                creditoRecebedor = true;
            }
        }
        return debitoPagador && creditoRecebedor;
    }

    private ValidatedRequest validarSolicitacao(
            PixDevolucaoRequest request,
            UUID chaveIdempotencia) {
        if (request == null) {
            throw new BusinessException("A solicitação de devolução PIX é obrigatória.");
        }
        if (chaveIdempotencia == null) {
            throw new BusinessException("O cabeçalho Idempotency-Key é obrigatório.");
        }
        String originalEndToEndId = identificador(
                request.originalEndToEndId(),
                "O EndToEndId original");
        String refundId = identificador(
                request.refundId(),
                "O identificador da devolução");
        BigDecimal valor = valorPositivo(request.valor());
        if (request.motivo() == null) {
            throw new BusinessException("O motivo da devolução MED é obrigatório.");
        }
        return new ValidatedRequest(
                originalEndToEndId,
                refundId,
                valor,
                request.motivo());
    }

    private String identificador(String valor, String campo) {
        if (valor == null) {
            throw new BusinessException(campo + " deve ser informado.");
        }
        String normalizado = valor.trim();
        if (!IDENTIFICADOR_PATTERN.matcher(normalizado).matches()) {
            throw new BusinessException(campo + " possui formato inválido.");
        }
        return normalizado;
    }

    private BigDecimal valorPositivo(BigDecimal valor) {
        if (valor == null
                || valor.signum() <= 0
                || valor.stripTrailingZeros().scale() > 2) {
            throw new BusinessException(
                    "O valor da devolução deve ser positivo e ter no máximo duas casas decimais.");
        }
        return valor.setScale(2, RoundingMode.UNNECESSARY);
    }

    private Cliente localizarTitular(String emailTitular) {
        if (emailTitular == null || emailTitular.isBlank()) {
            throw new BusinessException("Titular não autenticado.");
        }
        List<Cliente> titulares = clienteRepository.findByEmailIgnoreCase(
                emailTitular.trim());
        if (titulares.size() != 1 || titulares.get(0).getId() == null) {
            throw new BusinessException(
                    "Titular não encontrado ou cadastro inconsistente.");
        }
        return titulares.get(0);
    }

    private void validarTransacaoOriginal(Transacao original) {
        if (original.getId() == null
                || original.getContaOrigemId() == null
                || original.getContaDestinoId() == null
                || original.getContaOrigemId().equals(original.getContaDestinoId())
                || original.getValor() == null
                || original.getNossoNumero() == null) {
            throw new BusinessException(
                    "A transação PIX original possui dados inconsistentes.");
        }
    }

    private void validarTitularRecebedor(Cliente titular, Conta recebedorOriginal) {
        if (!Objects.equals(titular.getId(), recebedorOriginal.getClienteId())) {
            throw new BusinessException(
                    "Somente o titular recebedor pode devolver a transação PIX.");
        }
    }

    private String fingerprint(Long clienteId, ValidatedRequest request) {
        String canonical = String.join("\n",
                Long.toString(clienteId),
                request.originalEndToEndId(),
                request.refundId(),
                request.valor().toPlainString(),
                request.motivo().name());
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "O algoritmo SHA-256 não está disponível.",
                    exception);
        }
    }

    private void validarReserva(
            PixDevolucao devolucao,
            Transacao original,
            Cliente titular,
            String fingerprint) {
        if (!Objects.equals(devolucao.getTransacaoOriginalId(), original.getId())
                || !Objects.equals(devolucao.getClienteId(), titular.getId())
                || !fingerprint.equals(devolucao.getFingerprint())) {
            throw new BusinessException(
                    "A reserva de devolução não corresponde à solicitação.");
        }
    }

    private RefundCommand prepararComando(
            Transacao original,
            ValidatedRequest request) {
        BigDecimal totalDevolvido = devolucaoRepository
                .totalConcluidoPorTransacaoOriginal(original.getId());
        if (totalDevolvido == null) {
            totalDevolvido = ZERO;
        }
        try {
            return refundProcessor.prepare(new RefundRequest(
                    request.originalEndToEndId(),
                    request.refundId(),
                    original.getValor(),
                    totalDevolvido,
                    request.valor(),
                    request.motivo(),
                    clock.instant()));
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(exception.getMessage());
        }
    }

    private List<Conta> bloquearContas(Transacao original) {
        Long origemId = original.getContaOrigemId();
        Long destinoId = original.getContaDestinoId();
        Long primeiroId = Math.min(origemId, destinoId);
        Long segundoId = Math.max(origemId, destinoId);
        Conta primeira = contaRepository.findByIdForUpdate(primeiroId)
                .orElseThrow(() -> new BusinessException(
                        "Uma das contas da transação original não foi encontrada."));
        Conta segunda = contaRepository.findByIdForUpdate(segundoId)
                .orElseThrow(() -> new BusinessException(
                        "Uma das contas da transação original não foi encontrada."));
        return List.of(primeira, segunda);
    }

    private Conta contaPorId(List<Conta> contas, Long id) {
        return contas.stream()
                .filter(conta -> id.equals(conta.getId()))
                .findFirst()
                .orElseThrow(() -> new BusinessException(
                        "A conta da transação original não foi bloqueada."));
    }

    private void validarContasDevolucao(
            Cliente titular,
            Conta pagadorDevolucao,
            Conta recebedorDevolucao) {
        if (!CONTA_ATIVA.equals(pagadorDevolucao.getStatus())
                || !CONTA_ATIVA.equals(recebedorDevolucao.getStatus())) {
            throw new BusinessException(
                    "A devolução exige contas de origem e destino ativas.");
        }
        if (!Objects.equals(titular.getId(), pagadorDevolucao.getClienteId())) {
            throw new BusinessException(
                    "A conta pagadora da devolução não pertence ao titular autenticado.");
        }
    }

    private BigDecimal saldoMonetario(Conta conta) {
        if (conta.getSaldo() == null || conta.getSaldo().signum() < 0) {
            throw new BusinessException(
                    "Saldo indisponível para concluir a devolução PIX.");
        }
        try {
            return conta.getSaldo().setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException exception) {
            throw new BusinessException(
                    "O saldo da conta possui precisão monetária inválida.");
        }
    }

    private Transacao criarTransacaoDevolucao(
            Conta pagador,
            Conta recebedor,
            ValidatedRequest request) {
        Transacao transacao = new Transacao();
        transacao.setContaOrigemId(pagador.getId());
        transacao.setContaDestinoId(recebedor.getId());
        transacao.setValor(request.valor());
        transacao.setTipo(TIPO_DEVOLUCAO);
        transacao.setStatus("CONCLUIDA");
        transacao.setDescricao("Devolução PIX " + request.refundId());
        transacao.setNossoNumero("EBC" + UUID.randomUUID().toString().replace("-", ""));
        transacao.setCriadoEm(LocalDateTime.ofInstant(clock.instant(), FUSO_BRASIL));
        transacao.setChaveIdempotencia(null);
        return transacao;
    }

    private void publicarEvento(
            RefundCommand command,
            Transacao devolucao,
            Cliente titular) {
        PixMedRefundNotificationOrchestrator orchestrator =
                new PixMedRefundNotificationOrchestrator(refundProcessor, clock);
        RefundNotificationEvent event = orchestrator.createCompletedEvent(
                command,
                "EBC-PIX-DEV-" + devolucao.getId(),
                Long.toString(titular.getId()));
        try {
            outboxEventService.enfileirar(
                    EVENTO_DEVOLUCAO,
                    devolucao.getId(),
                    objectMapper.writeValueAsString(event.asMap()));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException(
                    "Não foi possível serializar o evento da devolução PIX.",
                    exception);
        }
    }

    private PixDevolucaoResponse resposta(
            Transacao original,
            PixDevolucao devolucao) {
        if (!PixDevolucao.CONCLUIDA.equals(devolucao.getStatus())
                || devolucao.getTransacaoDevolucaoId() == null) {
            throw new BusinessException(
                    "A devolução com esta chave ainda está sendo processada.");
        }
        return new PixDevolucaoResponse(
                original.getNossoNumero(),
                devolucao.getRefundId(),
                original.getId(),
                devolucao.getTransacaoDevolucaoId(),
                devolucao.getValor(),
                RefundReason.valueOf(devolucao.getMotivo()),
                RefundStatus.COMPLETED,
                devolucao.getCriadoEm());
    }

    private record ValidatedRequest(
            String originalEndToEndId,
            String refundId,
            BigDecimal valor,
            RefundReason motivo) {
    }
}

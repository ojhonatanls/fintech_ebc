// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.transferencia;

import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.common.logging.AuditLogger;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import br.com.ebc.core.ledger.LancamentoContabilService;
import br.com.ebc.core.ledger.LedgerSettlementEventPublisher;
import br.com.ebc.core.ledger.OutboxEventService;
import br.com.ebc.core.limite.LimiteService;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
public class TransferenciaService {

    private static final ZoneId FUSO_BRASIL = ZoneId.of("America/Sao_Paulo");
    private static final BigDecimal LIMITE_TRANSFERENCIA_MANUAL = new BigDecimal("100000.00");
    private static final LocalTime INICIO_MANUTENCAO = LocalTime.of(23, 50);
    private static final LocalTime FIM_MANUTENCAO = LocalTime.of(0, 10);
    private Clock clock = Clock.system(FUSO_BRASIL);

    @Autowired
    private ContaRepository contaRepository;

    @Autowired
    private ClienteRepository clienteRepository;

    @Autowired
    private TransacaoRepository transacaoRepository;

    @Autowired
    private AuditLogger auditLogger;

    @Autowired
    private TransferenciaIdempotenciaService idempotenciaService;

    @Autowired
    private LancamentoContabilService lancamentoContabilService;

    @Autowired
    private OutboxEventService outboxEventService;

    @Autowired
    private LedgerSettlementEventPublisher ledgerSettlementEventPublisher;

    @Autowired
    private LimiteService limiteService;

    private final ObjectMapper mapper = new ObjectMapper();

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Transacao transferir(TransferenciaRequest req, String emailTitular, UUID chaveIdempotencia) {
        return transferir(req, emailTitular, chaveIdempotencia, "TRANSFERENCIA");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Transacao transferirPix(TransferenciaRequest req, String emailTitular, UUID chaveIdempotencia) {
        return transferir(req, emailTitular, chaveIdempotencia, "PIX");
    }

    private Transacao transferir(
            TransferenciaRequest req,
            String emailTitular,
            UUID chaveIdempotencia,
            String tipoTransacao) {
        String contaOrigemNumero = validarNumeroConta(req == null ? null : req.contaOrigem());
        String contaDestinoNumero = validarNumeroConta(req == null ? null : req.contaDestino());
        if (contaOrigemNumero.equals(contaDestinoNumero)) {
            throw new BusinessException("A conta de origem e destino devem ser diferentes.");
        }

        BigDecimal valor = validarValor(req == null ? null : req.valor());
        Cliente titular = localizarTitular(emailTitular);
        String descricao = req.descricao() == null || req.descricao().isBlank()
                ? ("PIX".equals(tipoTransacao) ? "PIX" : "TED/PIX")
                : req.descricao().trim();
        if (descricao.length() > 255) {
            throw new BusinessException("Descricao da transferencia excede o limite permitido.");
        }

        Optional<Long> transacaoExistente = idempotenciaService.reservarOuConsultar(
                chaveIdempotencia,
                titular.getId(),
                contaOrigemNumero,
                contaDestinoNumero,
                valor.toPlainString(),
                descricao,
                tipoTransacao);
        if (transacaoExistente.isPresent()) {
            return transacaoRepository.findById(transacaoExistente.get())
                    .orElseThrow(() -> new BusinessException(
                            "Transacao idempotente nao encontrada no ledger."));
        }

        validarRegrasCompliance(valor);
        List<Conta> contas = contaRepository.findByNumeroInForUpdate(
                List.of(contaOrigemNumero, contaDestinoNumero));
        Conta origem = buscarContaUnica(contas, contaOrigemNumero);
        Conta destino = buscarContaUnica(contas, contaDestinoNumero);

        if (!Objects.equals(titular.getId(), origem.getClienteId())) {
            throw new BusinessException("Conta de origem não pertence ao titular autenticado.");
        }
        if (!"ATIVA".equals(origem.getStatus()) || !"ATIVA".equals(destino.getStatus())) {
            throw new BusinessException("Transferências exigem contas ativas.");
        }

        BigDecimal saldoOrigem = saldoMonetario(origem);
        BigDecimal saldoDestino = saldoMonetario(destino);
        if (saldoOrigem.compareTo(valor) < 0) {
            throw new BusinessException("Saldo insuficiente.");
        }
        if ("PIX".equals(tipoTransacao)) {
            limiteService.consumirPix(origem.getId(), valor);
        }

        auditLogger.logAction("TRANSFERENCIA", "SOLICITACAO");
        origem.setSaldo(saldoOrigem.subtract(valor));
        destino.setSaldo(saldoDestino.add(valor));
        contaRepository.save(origem);
        contaRepository.save(destino);

        Transacao transacao = new Transacao();
        transacao.setContaOrigemId(origem.getId());
        transacao.setContaDestinoId(destino.getId());
        transacao.setChaveIdempotencia(chaveIdempotencia);
        transacao.setValor(valor);
        transacao.setTipo(tipoTransacao);
        transacao.setStatus("CONCLUIDA");
        transacao.setDescricao(descricao);
        transacao.setCriadoEm(LocalDateTime.now(clock));
        transacao.setNossoNumero(generateEndToEndId());

        Transacao salva = transacaoRepository.save(transacao);
        lancamentoContabilService.registrarTransferencia(salva, origem, destino, valor);
        idempotenciaService.vincularTransacao(chaveIdempotencia, salva.getId());
        enfileirarEvento(salva, origem, destino);
        return salva;
    }

    private String validarNumeroConta(String numero) {
        if (numero == null || numero.isBlank()) {
            throw new BusinessException("As contas de origem e destino devem ser informadas.");
        }
        return numero.trim();
    }

    private BigDecimal validarValor(BigDecimal valorInformado) {
        if (valorInformado == null || valorInformado.signum() <= 0) {
            throw new BusinessException("O valor da transferência deve ser positivo.");
        }
        try {
            return valorInformado.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw new BusinessException("O valor da transferência deve ter no máximo duas casas decimais.");
        }
    }

    private void validarRegrasCompliance(BigDecimal valor) {
        if (valor.compareTo(LIMITE_TRANSFERENCIA_MANUAL) > 0) {
            throw new BusinessException("Limite máximo excedido para transferências manuais.");
        }
        if (janelaManutencaoAtiva(LocalTime.now(clock))) {
            throw new BusinessException(
                    "Manutenção noturna: transferências indisponíveis das 23:50 às 00:10.");
        }
    }

    static boolean janelaManutencaoAtiva(LocalTime hora) {
        return !hora.isBefore(INICIO_MANUTENCAO) || hora.isBefore(FIM_MANUTENCAO);
    }

    void setClock(Clock clock) {
        this.clock = Objects.requireNonNull(clock);
    }

    private Cliente localizarTitular(String emailTitular) {
        if (emailTitular == null || emailTitular.isBlank()) {
            throw new BusinessException("Titular não autenticado.");
        }
        List<Cliente> titulares = clienteRepository.findByEmailIgnoreCase(emailTitular.trim());
        if (titulares.size() != 1) {
            throw new BusinessException("Titular não encontrado ou cadastro inconsistente.");
        }
        return titulares.get(0);
    }

    private Conta buscarContaUnica(List<Conta> contas, String numero) {
        List<Conta> encontradas = contas.stream()
                .filter(conta -> numero.equals(conta.getNumero()))
                .toList();
        if (encontradas.size() != 1) {
            throw new BusinessException("Conta não encontrada ou cadastro inconsistente.");
        }
        return encontradas.get(0);
    }

    private BigDecimal saldoMonetario(Conta conta) {
        if (conta.getSaldo() == null || conta.getSaldo().signum() < 0) {
            throw new BusinessException("Saldo da conta indisponível para transferência.");
        }
        return conta.getSaldo().setScale(2, RoundingMode.UNNECESSARY);
    }

    private void enfileirarEvento(Transacao transacao, Conta origem, Conta destino) {
        Map<String, Object> evento = new HashMap<>();
        evento.put("transacaoId", transacao.getId());
        evento.put("valor", transacao.getValor());
        evento.put("origem", origem.getNumero());
        evento.put("destino", destino.getNumero());

        final String mensagem;
        try {
            mensagem = mapper.writeValueAsString(evento);
        } catch (JsonProcessingException e) {
            throw new BusinessException("Não foi possível preparar o evento da transferência.");
        }

        String tipoEvento = "PIX".equals(transacao.getTipo())
                ? "PIX_TRANSFERIDO"
                : "TRANSFERENCIA_CONCLUIDA";
        outboxEventService.enfileirar(tipoEvento, transacao.getId(), mensagem);
        ledgerSettlementEventPublisher.publish(transacao);
    }

    private String generateEndToEndId() {
        return "EBC" + UUID.randomUUID().toString().replace("-", "");
    }
}

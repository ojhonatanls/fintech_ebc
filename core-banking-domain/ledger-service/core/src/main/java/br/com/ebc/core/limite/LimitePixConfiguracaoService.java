// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.limite;

import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import br.com.ebc.core.ledger.OutboxEventService;
import br.com.ebc.pix.engine.PixLimitCalculatorService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@Service
public class LimitePixConfiguracaoService {

    static final BigDecimal LIMITE_DIARIO_PADRAO = new BigDecimal("20000.00");
    static final BigDecimal LIMITE_NOTURNO_PADRAO = new BigDecimal("1000.00");
    private static final ZoneId FUSO_PIX = ZoneId.of("America/Sao_Paulo");
    private static final int PRAZO_AUMENTO_HORAS = 24;

    private final ClienteRepository clienteRepository;
    private final ContaRepository contaRepository;
    private final LimitePixConfiguracaoRepository configuracaoRepository;
    private final LimitePixAlteracaoRepository alteracaoRepository;
    private final LimiteDiarioRepository limiteDiarioRepository;
    private final LimiteNoturnoPixRepository limiteNoturnoRepository;
    private final OutboxEventService outboxEventService;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private Clock clock = Clock.system(FUSO_PIX);

    public LimitePixConfiguracaoService(
            ClienteRepository clienteRepository,
            ContaRepository contaRepository,
            LimitePixConfiguracaoRepository configuracaoRepository,
            LimitePixAlteracaoRepository alteracaoRepository,
            LimiteDiarioRepository limiteDiarioRepository,
            LimiteNoturnoPixRepository limiteNoturnoRepository,
            OutboxEventService outboxEventService) {
        this.clienteRepository = clienteRepository;
        this.contaRepository = contaRepository;
        this.configuracaoRepository = configuracaoRepository;
        this.alteracaoRepository = alteracaoRepository;
        this.limiteDiarioRepository = limiteDiarioRepository;
        this.limiteNoturnoRepository = limiteNoturnoRepository;
        this.outboxEventService = outboxEventService;
    }

    @Transactional
    public LimitePixResponse consultar(String emailTitular, Long contaId) {
        validarTitular(emailTitular, contaId);
        LocalDateTime agora = LocalDateTime.now(clock);
        Optional<LimitePixConfiguracao> configuracao =
                configuracaoRepository.findByIdForUpdate(contaId);
        if (configuracao.isEmpty()) {
            return padrao(contaId);
        }
        LimitePixConfiguracao atual = configuracao.get();
        return resposta(aplicarPendentes(atual, agora), contaId);
    }

    @Transactional(readOnly = true)
    public List<LimitePixAlteracaoResponse> historico(String emailTitular, Long contaId) {
        validarTitular(emailTitular, contaId);
        return alteracaoRepository.findTop50ByContaIdOrderBySolicitadoEmDescIdDesc(contaId)
                .stream()
                .map(this::respostaAlteracao)
                .toList();
    }

    @Transactional
    public LimitePixResponse solicitar(
            String emailTitular,
            Long contaId,
            LimitePixRequest request) {
        validarTitular(emailTitular, contaId, true);
        if (request == null) {
            throw new BusinessException("Os limites PIX devem ser informados.");
        }

        BigDecimal diarioSolicitado = validarLimite(
                request.limiteDiario(), LIMITE_DIARIO_PADRAO, "diário");
        BigDecimal noturnoSolicitado = validarLimite(
                request.limiteNoturno(), LIMITE_NOTURNO_PADRAO, "noturno");
        LocalDateTime agora = LocalDateTime.now(clock);
        LimitePixConfiguracao configuracao = configuracaoRepository.findByIdForUpdate(contaId)
                .orElseGet(() -> novaConfiguracao(contaId, agora));
        aplicarPendentes(configuracao, agora);
        agendarOuAplicar(
                configuracao,
                LimitePixAlteracao.DIARIO,
                diarioSolicitado,
                configuracao.getLimiteDiario(),
                configuracao.getLimiteDiarioPendente(),
                agora);
        agendarOuAplicar(
                configuracao,
                LimitePixAlteracao.NOTURNO,
                noturnoSolicitado,
                configuracao.getLimiteNoturno(),
                configuracao.getLimiteNoturnoPendente(),
                agora);
        configuracao.setAtualizadoEm(agora);
        return resposta(configuracaoRepository.save(configuracao), contaId);
    }

    @Transactional
    public LimitesAtivos obterLimitesAtivos(Long contaId, LocalDateTime instante) {
        if (contaId == null || contaId <= 0 || instante == null) {
            throw new BusinessException("Conta e instante são obrigatórios para consultar limites PIX.");
        }
        Optional<LimitePixConfiguracao> configuracao =
                configuracaoRepository.findByIdForUpdate(contaId);
        if (configuracao.isEmpty()) {
            return new LimitesAtivos(LIMITE_DIARIO_PADRAO, LIMITE_NOTURNO_PADRAO);
        }
        LimitePixConfiguracao atual = aplicarPendentes(configuracao.get(), instante);
        return new LimitesAtivos(atual.getLimiteDiario(), atual.getLimiteNoturno());
    }

    public void validarTitular(String emailTitular, Long contaId) {
        validarTitular(emailTitular, contaId, false);
    }

    private void validarTitular(String emailTitular, Long contaId, boolean bloquearConta) {
        if (emailTitular == null || emailTitular.isBlank() || contaId == null || contaId <= 0) {
            throw new BusinessException("Titular e conta são obrigatórios.");
        }
        List<Cliente> titulares = clienteRepository.findByEmailIgnoreCase(emailTitular.trim());
        if (titulares.size() != 1) {
            throw new BusinessException("Titular não encontrado ou cadastro inconsistente.");
        }
        Optional<Conta> contaEncontrada = bloquearConta
                ? contaRepository.findByIdForUpdate(contaId)
                : contaRepository.findById(contaId);
        Conta conta = contaEncontrada
                .orElseThrow(() -> new BusinessException("Conta não encontrada."));
        if (!Objects.equals(titulares.get(0).getId(), conta.getClienteId())) {
            throw new BusinessException("A conta não pertence ao titular autenticado.");
        }
    }

    void setClock(Clock clock) {
        this.clock = clock;
    }

    private LimitePixResponse resposta(LimitePixConfiguracao configuracao, Long contaId) {
        return resposta(
                contaId,
                configuracao.getLimiteDiario(),
                configuracao.getLimiteNoturno(),
                configuracao.getLimiteDiarioPendente(),
                configuracao.getLimiteDiarioEfetivoEm(),
                configuracao.getLimiteNoturnoPendente(),
                configuracao.getLimiteNoturnoEfetivoEm());
    }

    private LimitePixResponse padrao(Long contaId) {
        return resposta(
                contaId,
                LIMITE_DIARIO_PADRAO,
                LIMITE_NOTURNO_PADRAO,
                null,
                null,
                null,
                null);
    }

    private LimitePixResponse resposta(
            Long contaId,
            BigDecimal limiteDiario,
            BigDecimal limiteNoturno,
            BigDecimal limiteDiarioPendente,
            LocalDateTime limiteDiarioEfetivoEm,
            BigDecimal limiteNoturnoPendente,
            LocalDateTime limiteNoturnoEfetivoEm) {
        OffsetDateTime instante = OffsetDateTime.now(clock);
        LocalDate dataLocal = instante.atZoneSameInstant(FUSO_PIX).toLocalDate();
        PixLimitCalculatorService calculadora = new PixLimitCalculatorService(
                limiteDiario, limiteNoturno, FUSO_PIX);
        LocalDate dataJanelaNoturna = calculadora.nightWindowDate(instante);
        LimiteDiario consumoDiario =
                limiteDiarioRepository.findByContaIdAndData(contaId, dataLocal);
        LimiteNoturnoPix consumoNoturno =
                limiteNoturnoRepository.findByContaIdAndDataJanela(contaId, dataJanelaNoturna);
        BigDecimal utilizadoDiario = consumoDiario == null || consumoDiario.getTotal() == null
                ? BigDecimal.ZERO.setScale(2)
                : consumoDiario.getTotal();
        BigDecimal utilizadoNoturno = consumoNoturno == null || consumoNoturno.getTotal() == null
                ? BigDecimal.ZERO.setScale(2)
                : consumoNoturno.getTotal();
        return new LimitePixResponse(
                contaId,
                limiteDiario,
                limiteNoturno,
                limiteDiarioPendente,
                limiteDiarioEfetivoEm,
                limiteNoturnoPendente,
                limiteNoturnoEfetivoEm,
                utilizadoDiario,
                restante(limiteDiario, utilizadoDiario),
                utilizadoNoturno,
                restante(limiteNoturno, utilizadoNoturno),
                dataJanelaNoturna,
                calculadora.isNightPeriod(instante));
    }

    private BigDecimal restante(BigDecimal limite, BigDecimal utilizado) {
        return limite.subtract(utilizado).max(BigDecimal.ZERO)
                .setScale(2, RoundingMode.UNNECESSARY);
    }

    private LimitePixConfiguracao novaConfiguracao(Long contaId, LocalDateTime agora) {
        LimitePixConfiguracao configuracao = new LimitePixConfiguracao();
        configuracao.setContaId(contaId);
        configuracao.setLimiteDiario(LIMITE_DIARIO_PADRAO);
        configuracao.setLimiteNoturno(LIMITE_NOTURNO_PADRAO);
        configuracao.setAtualizadoEm(agora);
        return configuracao;
    }

    private LimitePixConfiguracao aplicarPendentes(
            LimitePixConfiguracao configuracao,
            LocalDateTime instante) {
        boolean alterado = false;
        if (configuracao.getLimiteDiarioPendente() != null
                && !instante.isBefore(configuracao.getLimiteDiarioEfetivoEm())) {
            configuracao.setLimiteDiario(configuracao.getLimiteDiarioPendente());
            configuracao.setLimiteDiarioPendente(null);
            configuracao.setLimiteDiarioEfetivoEm(null);
            finalizarAlteracao(configuracao.getContaId(), LimitePixAlteracao.DIARIO,
                    LimitePixAlteracao.APLICADA, instante);
            alterado = true;
        }
        if (configuracao.getLimiteNoturnoPendente() != null
                && !instante.isBefore(configuracao.getLimiteNoturnoEfetivoEm())) {
            configuracao.setLimiteNoturno(configuracao.getLimiteNoturnoPendente());
            configuracao.setLimiteNoturnoPendente(null);
            configuracao.setLimiteNoturnoEfetivoEm(null);
            finalizarAlteracao(configuracao.getContaId(), LimitePixAlteracao.NOTURNO,
                    LimitePixAlteracao.APLICADA, instante);
            alterado = true;
        }
        if (alterado) {
            configuracao.setAtualizadoEm(instante);
            configuracaoRepository.save(configuracao);
        }
        return configuracao;
    }

    private void agendarOuAplicar(
            LimitePixConfiguracao configuracao,
            String tipo,
            BigDecimal solicitado,
            BigDecimal limiteAtual,
            BigDecimal pendente,
            LocalDateTime agora) {
        if (solicitado.compareTo(limiteAtual) <= 0) {
            boolean cancelouPendente = pendente != null;
            if (cancelouPendente) {
                cancelarAlteracao(configuracao.getContaId(), tipo, agora);
            }
            if (solicitado.compareTo(limiteAtual) != 0 || cancelouPendente) {
                registrarAlteracao(
                        configuracao.getContaId(),
                        tipo,
                        limiteAtual,
                        solicitado,
                        LimitePixAlteracao.APLICADA,
                        agora,
                        agora,
                        agora);
            }
            definirLimite(configuracao, tipo, solicitado, null, null);
            return;
        }

        if (pendente != null && solicitado.compareTo(pendente) == 0) {
            return;
        }
        if (pendente != null) {
            cancelarAlteracao(configuracao.getContaId(), tipo, agora);
        }
        LocalDateTime efetivoEm = agora.plusHours(PRAZO_AUMENTO_HORAS);
        definirLimite(configuracao, tipo, limiteAtual, solicitado, efetivoEm);
        registrarAlteracao(
                configuracao.getContaId(),
                tipo,
                limiteAtual,
                solicitado,
                LimitePixAlteracao.PENDENTE,
                agora,
                efetivoEm,
                null);
    }

    private void definirLimite(
            LimitePixConfiguracao configuracao,
            String tipo,
            BigDecimal limite,
            BigDecimal pendente,
            LocalDateTime efetivoEm) {
        if (LimitePixAlteracao.DIARIO.equals(tipo)) {
            configuracao.setLimiteDiario(limite);
            configuracao.setLimiteDiarioPendente(pendente);
            configuracao.setLimiteDiarioEfetivoEm(efetivoEm);
            return;
        }
        configuracao.setLimiteNoturno(limite);
        configuracao.setLimiteNoturnoPendente(pendente);
        configuracao.setLimiteNoturnoEfetivoEm(efetivoEm);
    }

    private void registrarAlteracao(
            Long contaId,
            String tipo,
            BigDecimal anterior,
            BigDecimal solicitado,
            String status,
            LocalDateTime solicitadoEm,
            LocalDateTime efetivoEm,
            LocalDateTime finalizadaEm) {
        LimitePixAlteracao alteracao = new LimitePixAlteracao();
        alteracao.setContaId(contaId);
        alteracao.setTipo(tipo);
        alteracao.setValorAnterior(anterior);
        alteracao.setValorSolicitado(solicitado);
        alteracao.setStatus(status);
        alteracao.setSolicitadoEm(solicitadoEm);
        alteracao.setEfetivoEm(efetivoEm);
        alteracao.setFinalizadaEm(finalizadaEm);
        enfileirarEvento(alteracaoRepository.save(alteracao));
    }

    private void cancelarAlteracao(Long contaId, String tipo, LocalDateTime instante) {
        alteracaoRepository.findTopByContaIdAndTipoAndStatusOrderBySolicitadoEmDescIdDesc(
                        contaId, tipo, LimitePixAlteracao.PENDENTE)
                .ifPresent(alteracao -> {
                    alteracao.setStatus(LimitePixAlteracao.CANCELADA);
                    alteracao.setFinalizadaEm(instante);
                    enfileirarEvento(alteracaoRepository.save(alteracao));
                });
    }

    private void finalizarAlteracao(
            Long contaId,
            String tipo,
            String status,
            LocalDateTime instante) {
        alteracaoRepository.findTopByContaIdAndTipoAndStatusOrderBySolicitadoEmDescIdDesc(
                        contaId, tipo, LimitePixAlteracao.PENDENTE)
                .ifPresent(alteracao -> {
                    alteracao.setStatus(status);
                    alteracao.setFinalizadaEm(instante);
                    enfileirarEvento(alteracaoRepository.save(alteracao));
                });
    }

    private void enfileirarEvento(LimitePixAlteracao alteracao) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("alteracaoId", alteracao.getId());
        payload.put("contaId", alteracao.getContaId());
        payload.put("tipo", alteracao.getTipo());
        payload.put("valorAnterior", alteracao.getValorAnterior().toPlainString());
        payload.put("valorSolicitado", alteracao.getValorSolicitado().toPlainString());
        payload.put("status", alteracao.getStatus());
        payload.put("solicitadoEm", alteracao.getSolicitadoEm().toString());
        payload.put("efetivoEm", alteracao.getEfetivoEm().toString());
        payload.put("finalizadaEm", alteracao.getFinalizadaEm() == null
                ? null
                : alteracao.getFinalizadaEm().toString());
        try {
            String mensagem = objectMapper.writeValueAsString(payload);
            outboxEventService.enfileirar(
                    "PIX_LIMITE_ALTERACAO", alteracao.getContaId(), mensagem);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(
                    "Não foi possível serializar a alteração do limite PIX.", e);
        }
    }

    private LimitePixAlteracaoResponse respostaAlteracao(LimitePixAlteracao alteracao) {
        return new LimitePixAlteracaoResponse(
                alteracao.getId(),
                alteracao.getTipo(),
                alteracao.getValorAnterior(),
                alteracao.getValorSolicitado(),
                alteracao.getStatus(),
                alteracao.getSolicitadoEm(),
                alteracao.getEfetivoEm(),
                alteracao.getFinalizadaEm());
    }

    private BigDecimal validarLimite(BigDecimal valor, BigDecimal maximo, String tipo) {
        if (valor == null || valor.signum() <= 0
                || valor.compareTo(maximo) > 0
                || valor.stripTrailingZeros().scale() > 2) {
            throw new BusinessException("O limite " + tipo
                    + " deve ser positivo, ter até duas casas decimais e não exceder o padrão.");
        }
        try {
            return valor.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw new BusinessException("O limite " + tipo + " deve ter no máximo duas casas decimais.");
        }
    }

    public record LimitesAtivos(BigDecimal diario, BigDecimal noturno) {
    }
}

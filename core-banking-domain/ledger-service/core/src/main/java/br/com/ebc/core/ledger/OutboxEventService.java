// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import br.com.ebc.core.transacao.Transacao;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class OutboxEventService {

    private static final int TAMANHO_LOTE = 50;
    private static final int DURACAO_LEASE_SEGUNDOS = 60;
    private static final int MAXIMO_TENTATIVAS = 12;
    private static final int MAXIMO_DETALHE = 500;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final OutboxEventRepository outboxRepository;
    private final OutboxEventAttemptRepository attemptRepository;
    private final LedgerSettlementBatchRepository settlementBatchRepository;

    public OutboxEventService(
            OutboxEventRepository outboxRepository,
            OutboxEventAttemptRepository attemptRepository,
            LedgerSettlementBatchRepository settlementBatchRepository) {
        this.outboxRepository = outboxRepository;
        this.attemptRepository = attemptRepository;
        this.settlementBatchRepository = settlementBatchRepository;
    }

    @Transactional
    public OutboxEvent enfileirar(String eventType, Long aggregateId, String payload) {
        if (eventType == null || eventType.isBlank() || aggregateId == null
                || payload == null || payload.isBlank()) {
            throw new IllegalArgumentException("Evento da outbox incompleto");
        }
        if (eventType.length() > 100 || aggregateId <= 0) {
            throw new IllegalArgumentException("Evento da outbox fora do limite permitido");
        }

        LocalDateTime agora = LocalDateTime.now();
        OutboxEvent evento = new OutboxEvent();
        evento.setId(UUID.randomUUID());
        evento.setAggregateId(aggregateId);
        evento.setEventType(eventType);
        evento.setPayload(payload);
        evento.setStatus(OutboxEvent.PENDENTE);
        evento.setAttempts(0);
        evento.setReplayCount(0);
        evento.setAvailableAt(agora);
        evento.setCreatedAt(agora);
        return outboxRepository.save(evento);
    }

    @Transactional
    public OutboxEvent enfileirarTransacao(String eventType, Transacao transacao) {
        if (transacao == null || transacao.getId() == null || transacao.getValor() == null) {
            throw new IllegalArgumentException("Transacao persistida e obrigatoria para a outbox");
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("transacaoId", transacao.getId());
        payload.put("tipo", transacao.getTipo());
        payload.put("status", transacao.getStatus());
        payload.put("valor", transacao.getValor().toPlainString());
        payload.put("criadoEm", transacao.getCriadoEm() == null
                ? null
                : transacao.getCriadoEm().toString());
        try {
            return enfileirar(eventType, transacao.getId(), objectMapper.writeValueAsString(payload));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Nao foi possivel serializar o evento da transacao", e);
        }
    }

    @Transactional
    public List<OutboxEvent> reservarPendentes() {
        LocalDateTime agora = LocalDateTime.now();
        List<OutboxEvent> eventos = outboxRepository.buscarPendentesParaProcessar(
                agora, PageRequest.of(0, TAMANHO_LOTE));
        for (OutboxEvent evento : eventos) {
            UUID leaseAnterior = evento.getLeaseToken();
            if (OutboxEvent.PROCESSANDO.equals(evento.getStatus())) {
                registrar(
                        evento,
                        OutboxEventAttempt.LEASE_RECOVERED,
                        leaseAnterior,
                        "outbox-recovery",
                        "LEASE_EXPIRED");
            }
            UUID leaseToken = UUID.randomUUID();
            evento.setStatus(OutboxEvent.PROCESSANDO);
            evento.setAttempts(evento.getAttempts() + 1);
            evento.setLeaseToken(leaseToken);
            evento.setLeaseUntil(agora.plusSeconds(DURACAO_LEASE_SEGUNDOS));
            registrar(
                    evento,
                    OutboxEventAttempt.RESERVED,
                    leaseToken,
                    "outbox-publisher",
                    null);
        }
        return eventos;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void marcarPublicado(UUID eventoId, UUID leaseToken) {
        LocalDateTime agora = LocalDateTime.now();
        OutboxEvent evento = buscarBloqueado(eventoId);
        validarLease(evento, leaseToken, agora);
        evento.setStatus(OutboxEvent.PUBLICADO);
        evento.setPublishedAt(agora);
        evento.setLeaseUntil(null);
        evento.setLeaseToken(null);
        evento.setDeadLetteredAt(null);
        evento.setLastError(null);
        outboxRepository.save(evento);
        registrar(
                evento,
                OutboxEventAttempt.PUBLISHED,
                leaseToken,
                "outbox-publisher",
                null);
        atualizarEstadoLoteLiquidacao(evento, LedgerSettlementBatch.PUBLICADO);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void reagendar(UUID eventoId, UUID leaseToken, String tipoFalha) {
        LocalDateTime agora = LocalDateTime.now();
        String erro = normalizarDetalhe(tipoFalha, "tipoFalha");
        OutboxEvent evento = buscarBloqueado(eventoId);
        validarLease(evento, leaseToken, agora);
        evento.setLeaseUntil(null);
        evento.setLeaseToken(null);
        evento.setLastError(erro);
        if (evento.getAttempts() >= MAXIMO_TENTATIVAS) {
            evento.setStatus(OutboxEvent.DEAD_LETTER);
            evento.setDeadLetteredAt(agora);
            outboxRepository.save(evento);
            registrar(
                    evento,
                    OutboxEventAttempt.DEAD_LETTERED,
                    leaseToken,
                    "outbox-publisher",
                    erro);
            atualizarEstadoLoteLiquidacao(evento, LedgerSettlementBatch.FALHA_FINAL);
            return;
        }
        evento.setStatus(OutboxEvent.PENDENTE);
        evento.setAvailableAt(agora.plusSeconds(atrasoPara(evento.getAttempts())));
        outboxRepository.save(evento);
        registrar(
                evento,
                OutboxEventAttempt.RETRY_SCHEDULED,
                leaseToken,
                "outbox-publisher",
                erro);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public OutboxEvent reprocessar(
            UUID eventoId,
            String operadorId,
            String motivo) {
        String operador = normalizarOperador(operadorId);
        String detalhe = normalizarDetalhe(motivo, "motivo");
        LocalDateTime agora = LocalDateTime.now();
        OutboxEvent evento = buscarBloqueado(eventoId);
        if (!OutboxEvent.DEAD_LETTER.equals(evento.getStatus())) {
            throw new IllegalStateException(
                    "Somente eventos em dead-letter podem ser reprocessados");
        }
        evento.setStatus(OutboxEvent.PENDENTE);
        evento.setAttempts(0);
        evento.setReplayCount(evento.getReplayCount() + 1);
        evento.setAvailableAt(agora);
        evento.setLeaseUntil(null);
        evento.setLeaseToken(null);
        evento.setDeadLetteredAt(null);
        evento.setPublishedAt(null);
        evento.setLastError(null);
        outboxRepository.save(evento);
        registrar(
                evento,
                OutboxEventAttempt.REPLAYED,
                null,
                operador,
                detalhe);
        atualizarEstadoLoteLiquidacao(evento, LedgerSettlementBatch.ENFILEIRADO);
        return evento;
    }

    @Transactional(readOnly = true)
    public List<OutboxEvent> listarDeadLetters(int limite) {
        if (limite < 1 || limite > 500) {
            throw new IllegalArgumentException("limite deve estar entre 1 e 500");
        }
        return outboxRepository.findByStatusOrderByDeadLetteredAtAsc(
                OutboxEvent.DEAD_LETTER,
                PageRequest.of(0, limite)).getContent();
    }

    @Transactional(readOnly = true)
    public List<OutboxEventAttempt> historico(UUID eventoId) {
        if (eventoId == null || !outboxRepository.existsById(eventoId)) {
            throw new IllegalStateException("Evento outbox nao encontrado");
        }
        return attemptRepository.findByEventIdOrderByIdAsc(eventoId);
    }

    @Transactional(readOnly = true)
    public OutboxQueueSnapshot resumoFila() {
        return new OutboxQueueSnapshot(
                outboxRepository.countByStatus(OutboxEvent.PENDENTE),
                outboxRepository.countByStatus(OutboxEvent.PROCESSANDO),
                outboxRepository.countByStatus(OutboxEvent.PUBLICADO),
                outboxRepository.countByStatus(OutboxEvent.DEAD_LETTER));
    }

    private OutboxEvent buscarBloqueado(UUID eventoId) {
        if (eventoId == null) {
            throw new IllegalArgumentException("Identificador de evento obrigatorio");
        }
        return outboxRepository.buscarPorIdComBloqueio(eventoId)
                .orElseThrow(() -> new IllegalStateException("Evento outbox nao encontrado"));
    }

    private void validarLease(
            OutboxEvent evento,
            UUID leaseToken,
            LocalDateTime agora) {
        if (leaseToken == null
                || !OutboxEvent.PROCESSANDO.equals(evento.getStatus())
                || !leaseToken.equals(evento.getLeaseToken())
                || evento.getLeaseUntil() == null
                || !evento.getLeaseUntil().isAfter(agora)) {
            throw new IllegalStateException(
                    "Lease do evento expirou ou pertence a outro processamento");
        }
    }

    private long atrasoPara(int tentativas) {
        long expoente = Math.min(Math.max(tentativas - 1L, 0L), 10L);
        return Math.min(3600L, 5L * (1L << expoente));
    }

    private void registrar(
            OutboxEvent evento,
            String outcome,
            UUID leaseToken,
            String actorId,
            String detail) {
        OutboxEventAttempt attempt = new OutboxEventAttempt();
        attempt.setEventId(evento.getId());
        attempt.setAttemptNumber(evento.getAttempts());
        attempt.setLeaseToken(leaseToken);
        attempt.setOutcome(outcome);
        attempt.setActorId(actorId);
        attempt.setDetail(detail);
        attempt.setOccurredAt(LocalDateTime.now());
        attemptRepository.save(attempt);
    }

    private void atualizarEstadoLoteLiquidacao(OutboxEvent evento, String status) {
        if (!LedgerSettlementEventPublisher.BATCH_EVENT_TYPE.equals(evento.getEventType())) {
            return;
        }
        int atualizados = settlementBatchRepository.updateStatusByOutboxEventId(
                evento.getId(),
                status);
        if (atualizados != 1) {
            throw new IllegalStateException(
                    "O lote de liquidação associado ao evento não foi encontrado.");
        }
    }

    private String normalizarOperador(String operadorId) {
        if (operadorId == null || operadorId.isBlank()
                || operadorId.trim().length() > 100) {
            throw new IllegalArgumentException("operadorId invalido");
        }
        return operadorId.trim();
    }

    private String normalizarDetalhe(String detalhe, String campo) {
        if (detalhe == null || detalhe.isBlank()) {
            throw new IllegalArgumentException(campo + " obrigatorio");
        }
        String normalizado = detalhe.trim();
        if (normalizado.length() > MAXIMO_DETALHE) {
            return normalizado.substring(0, MAXIMO_DETALHE);
        }
        return normalizado;
    }
}

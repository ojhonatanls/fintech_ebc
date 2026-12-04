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
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final OutboxEventRepository outboxRepository;

    public OutboxEventService(OutboxEventRepository outboxRepository) {
        this.outboxRepository = outboxRepository;
    }

    @Transactional
    public OutboxEvent enfileirar(String eventType, Long aggregateId, String payload) {
        if (eventType == null || eventType.isBlank() || aggregateId == null
                || payload == null || payload.isBlank()) {
            throw new IllegalArgumentException("Evento da outbox incompleto");
        }

        LocalDateTime agora = LocalDateTime.now();
        OutboxEvent evento = new OutboxEvent();
        evento.setId(UUID.randomUUID());
        evento.setAggregateId(aggregateId);
        evento.setEventType(eventType);
        evento.setPayload(payload);
        evento.setStatus(OutboxEvent.PENDENTE);
        evento.setAttempts(0);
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
            evento.setStatus(OutboxEvent.PROCESSANDO);
            evento.setAttempts(evento.getAttempts() + 1);
            evento.setLeaseUntil(agora.plusSeconds(DURACAO_LEASE_SEGUNDOS));
        }
        return eventos;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void marcarPublicado(UUID eventoId) {
        OutboxEvent evento = outboxRepository.findById(eventoId)
                .orElseThrow(() -> new IllegalStateException("Evento outbox nao encontrado"));
        evento.setStatus(OutboxEvent.PUBLICADO);
        evento.setPublishedAt(LocalDateTime.now());
        evento.setLeaseUntil(null);
        evento.setLastError(null);
        outboxRepository.save(evento);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void reagendar(UUID eventoId, String tipoFalha) {
        OutboxEvent evento = outboxRepository.findById(eventoId)
                .orElseThrow(() -> new IllegalStateException("Evento outbox nao encontrado"));
        long expoente = Math.min(Math.max(evento.getAttempts() - 1L, 0L), 10L);
        long atrasoSegundos = Math.min(3600L, 5L * (1L << expoente));
        evento.setStatus(OutboxEvent.PENDENTE);
        evento.setAvailableAt(LocalDateTime.now().plusSeconds(atrasoSegundos));
        evento.setLeaseUntil(null);
        evento.setLastError(tipoFalha);
        outboxRepository.save(evento);
    }
}

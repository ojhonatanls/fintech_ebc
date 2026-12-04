package br.com.ebc.core.ledger;

import br.com.ebc.core.transacao.Transacao;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxEventServiceTest {

    @Mock
    private OutboxEventRepository outboxRepository;

    @InjectMocks
    private OutboxEventService service;

    @Test
    void criaEventoComIdentificadorDeTransacaoEValorMonetarioTextual() {
        Transacao transacao = new Transacao();
        transacao.setId(91L);
        transacao.setTipo("PIX");
        transacao.setStatus("CONCLUIDA");
        transacao.setValor(new BigDecimal("15.20"));
        transacao.setCriadoEm(LocalDateTime.of(2026, 6, 1, 10, 30));
        when(outboxRepository.save(any(OutboxEvent.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        OutboxEvent evento = service.enfileirarTransacao("PIX_TRANSFERIDO", transacao);

        assertEquals(91L, evento.getAggregateId());
        assertEquals("PIX_TRANSFERIDO", evento.getEventType());
        assertEquals(OutboxEvent.PENDENTE, evento.getStatus());
        assertNotNull(evento.getId());
        org.junit.jupiter.api.Assertions.assertTrue(evento.getPayload().contains("\"valor\":\"15.20\""));
        verify(outboxRepository).save(any(OutboxEvent.class));
    }

    @Test
    void reservaEventosEEstabeleceLeaseAntesDaPublicacao() {
        OutboxEvent evento = new OutboxEvent();
        evento.setId(UUID.randomUUID());
        evento.setStatus(OutboxEvent.PENDENTE);
        evento.setAttempts(0);
        when(outboxRepository.buscarPendentesParaProcessar(any(), any())).thenReturn(List.of(evento));

        List<OutboxEvent> reservados = service.reservarPendentes();

        assertEquals(1, reservados.size());
        assertEquals(OutboxEvent.PROCESSANDO, evento.getStatus());
        assertEquals(1, evento.getAttempts());
        assertNotNull(evento.getLeaseUntil());
    }

    @Test
    void reagendaFalhaComAtrasoERejeitaEventoInexistente() {
        UUID eventoId = UUID.randomUUID();
        OutboxEvent evento = new OutboxEvent();
        evento.setId(eventoId);
        evento.setAttempts(2);
        when(outboxRepository.findById(eventoId)).thenReturn(Optional.of(evento));
        when(outboxRepository.save(evento)).thenReturn(evento);

        LocalDateTime antes = LocalDateTime.now();
        service.reagendar(eventoId, "TimeoutException");

        assertEquals(OutboxEvent.PENDENTE, evento.getStatus());
        assertEquals("TimeoutException", evento.getLastError());
        org.junit.jupiter.api.Assertions.assertFalse(
                evento.getAvailableAt().isBefore(antes.plusSeconds(9)));

        UUID ausente = UUID.randomUUID();
        when(outboxRepository.findById(ausente)).thenReturn(Optional.empty());
        assertThrows(IllegalStateException.class, () -> service.marcarPublicado(ausente));
    }
}

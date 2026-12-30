// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import br.com.ebc.core.infrastructure.email.KafkaProducerService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OutboxEventPublisherTest {

    @Mock
    private OutboxEventService outboxService;

    @Mock
    private KafkaProducerService kafkaProducer;

    @InjectMocks
    private OutboxEventPublisher publisher;

    @Test
    void confirmacaoKafkaConcluiSomenteLeaseReservado() {
        OutboxEvent event = reservedEvent();
        when(outboxService.reservarPendentes()).thenReturn(List.of(event));
        when(kafkaProducer.enviarTransacao(event.getPayload()))
                .thenReturn(CompletableFuture.completedFuture(null));

        publisher.publicarPendentes();

        verify(outboxService).marcarPublicado(event.getId(), event.getLeaseToken());
        verify(outboxService, never()).reagendar(
                event.getId(), event.getLeaseToken(), "IllegalStateException");
    }

    @Test
    void falhaAssincronaReagendaComTokenDoLease() {
        OutboxEvent event = reservedEvent();
        when(outboxService.reservarPendentes()).thenReturn(List.of(event));
        when(kafkaProducer.enviarTransacao(event.getPayload()))
                .thenReturn(CompletableFuture.failedFuture(
                        new IllegalArgumentException("broker unavailable")));

        publisher.publicarPendentes();

        verify(outboxService).reagendar(
                event.getId(),
                event.getLeaseToken(),
                "IllegalArgumentException");
        verify(outboxService, never()).marcarPublicado(
                event.getId(), event.getLeaseToken());
    }

    @Test
    void falhaSincronaAoIniciarPublicacaoTambemReagenda() {
        OutboxEvent event = reservedEvent();
        when(outboxService.reservarPendentes()).thenReturn(List.of(event));
        when(kafkaProducer.enviarTransacao(event.getPayload()))
                .thenThrow(new IllegalStateException("producer closed"));

        publisher.publicarPendentes();

        verify(outboxService).reagendar(
                event.getId(),
                event.getLeaseToken(),
                "IllegalStateException");
    }

    @Test
    void futureNuloNaoEConsideradoConfirmacaoDePublicacao() {
        OutboxEvent event = reservedEvent();
        when(outboxService.reservarPendentes()).thenReturn(List.of(event));
        when(kafkaProducer.enviarTransacao(event.getPayload())).thenReturn(null);

        publisher.publicarPendentes();

        verify(outboxService).reagendar(
                event.getId(),
                event.getLeaseToken(),
                "IllegalStateException");
        verify(outboxService, never()).marcarPublicado(
                event.getId(), event.getLeaseToken());
    }

    private OutboxEvent reservedEvent() {
        OutboxEvent event = new OutboxEvent();
        event.setId(UUID.randomUUID());
        event.setPayload("{\"eventType\":\"LEDGER_SETTLEMENT_V1\"}");
        event.setLeaseToken(UUID.randomUUID());
        event.setStatus(OutboxEvent.PROCESSANDO);
        return event;
    }
}

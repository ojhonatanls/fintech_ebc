// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import br.com.ebc.core.transacao.Transacao;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxEventServiceTest {

    @Mock
    private OutboxEventRepository outboxRepository;

    @Mock
    private OutboxEventAttemptRepository attemptRepository;

    @Mock
    private LedgerSettlementBatchRepository settlementBatchRepository;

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
        assertEquals(0, evento.getReplayCount());
        assertNotNull(evento.getId());
        assertTrue(evento.getPayload().contains("\"valor\":\"15.20\""));
        verify(outboxRepository).save(any(OutboxEvent.class));
    }

    @Test
    void rejeitaEventoSemCamposObrigatoriosOuAggregateInvalido() {
        assertThrows(IllegalArgumentException.class,
                () -> service.enfileirar("", 1L, "{}"));
        assertThrows(IllegalArgumentException.class,
                () -> service.enfileirar("PIX", null, "{}"));
        assertThrows(IllegalArgumentException.class,
                () -> service.enfileirar("PIX", 0L, "{}"));
        assertThrows(IllegalArgumentException.class,
                () -> service.enfileirar("PIX", 1L, " "));
        assertThrows(IllegalArgumentException.class,
                () -> service.enfileirar("x".repeat(101), 1L, "{}"));
        verify(outboxRepository, never()).save(any(OutboxEvent.class));
    }

    @Test
    void enfileirarTransacaoRejeitaTransacaoNaoPersistida() {
        assertThrows(IllegalArgumentException.class,
                () -> service.enfileirarTransacao("PIX", null));
        Transacao transacao = new Transacao();
        transacao.setValor(new BigDecimal("2.00"));
        assertThrows(IllegalArgumentException.class,
                () -> service.enfileirarTransacao("PIX", transacao));
    }

    @Test
    void reservaEventosComTokenUnicoERegistraTentativa() {
        OutboxEvent evento = evento(OutboxEvent.PENDENTE, 0);
        when(outboxRepository.buscarPendentesParaProcessar(any(), any()))
                .thenReturn(List.of(evento));

        List<OutboxEvent> reservados = service.reservarPendentes();

        assertEquals(1, reservados.size());
        assertEquals(OutboxEvent.PROCESSANDO, evento.getStatus());
        assertEquals(1, evento.getAttempts());
        assertNotNull(evento.getLeaseUntil());
        assertNotNull(evento.getLeaseToken());
        ArgumentCaptor<OutboxEventAttempt> audit =
                ArgumentCaptor.forClass(OutboxEventAttempt.class);
        verify(attemptRepository).save(audit.capture());
        assertEquals(OutboxEventAttempt.RESERVED, audit.getValue().getOutcome());
        assertEquals(evento.getLeaseToken(), audit.getValue().getLeaseToken());
    }

    @Test
    void reservaRecuperaLeaseExpiradoEEmiteNovoToken() {
        OutboxEvent evento = evento(OutboxEvent.PROCESSANDO, 2);
        UUID expiredToken = UUID.randomUUID();
        evento.setLeaseToken(expiredToken);
        evento.setLeaseUntil(LocalDateTime.now().minusSeconds(1));
        when(outboxRepository.buscarPendentesParaProcessar(any(), any()))
                .thenReturn(List.of(evento));

        service.reservarPendentes();

        assertEquals(3, evento.getAttempts());
        assertNotNull(evento.getLeaseToken());
        assertFalse(expiredToken.equals(evento.getLeaseToken()));
        ArgumentCaptor<OutboxEventAttempt> audit =
                ArgumentCaptor.forClass(OutboxEventAttempt.class);
        verify(attemptRepository, org.mockito.Mockito.times(2)).save(audit.capture());
        assertEquals(OutboxEventAttempt.LEASE_RECOVERED, audit.getAllValues().get(0).getOutcome());
        assertEquals(expiredToken, audit.getAllValues().get(0).getLeaseToken());
        assertEquals(OutboxEventAttempt.RESERVED, audit.getAllValues().get(1).getOutcome());
    }

    @Test
    void reservaLoteMaximoSemReutilizarTokensDePosse() {
        List<OutboxEvent> batch = java.util.stream.IntStream.range(0, 50)
                .mapToObj(index -> evento(OutboxEvent.PENDENTE, 0))
                .toList();
        when(outboxRepository.buscarPendentesParaProcessar(any(), any()))
                .thenReturn(batch);

        List<OutboxEvent> reserved = service.reservarPendentes();

        Set<UUID> leaseTokens = new HashSet<>();
        for (OutboxEvent event : reserved) {
            leaseTokens.add(event.getLeaseToken());
            assertEquals(OutboxEvent.PROCESSANDO, event.getStatus());
            assertEquals(1, event.getAttempts());
        }
        assertEquals(50, reserved.size());
        assertEquals(50, leaseTokens.size());
        verify(outboxRepository).buscarPendentesParaProcessar(
                any(LocalDateTime.class), eq(PageRequest.of(0, 50)));
        verify(attemptRepository, org.mockito.Mockito.times(50))
                .save(any(OutboxEventAttempt.class));
    }

    @Test
    void marcaPublicadoApenasComLeaseAtualAindaValido() {
        OutboxEvent evento = evento(OutboxEvent.PROCESSANDO, 1);
        evento.setEventType(LedgerSettlementEventPublisher.BATCH_EVENT_TYPE);
        UUID token = UUID.randomUUID();
        evento.setLeaseToken(token);
        evento.setLeaseUntil(LocalDateTime.now().plusSeconds(20));
        when(outboxRepository.buscarPorIdComBloqueio(evento.getId()))
                .thenReturn(Optional.of(evento));
        when(settlementBatchRepository.updateStatusByOutboxEventId(
                evento.getId(), LedgerSettlementBatch.PUBLICADO))
                .thenReturn(1);

        service.marcarPublicado(evento.getId(), token);

        assertEquals(OutboxEvent.PUBLICADO, evento.getStatus());
        assertNotNull(evento.getPublishedAt());
        assertNull(evento.getLeaseToken());
        assertNull(evento.getLeaseUntil());
        verify(outboxRepository).save(evento);
        verify(attemptRepository).save(any(OutboxEventAttempt.class));
        verify(settlementBatchRepository).updateStatusByOutboxEventId(
                evento.getId(), LedgerSettlementBatch.PUBLICADO);
    }

    @Test
    void publicacaoDeEventoNaoRelacionadoNaoAlteraLoteDeLiquidacao() {
        OutboxEvent evento = evento(OutboxEvent.PROCESSANDO, 1);
        evento.setEventType("PIX_TRANSFERIDO");
        UUID token = lease(evento);
        when(outboxRepository.buscarPorIdComBloqueio(evento.getId()))
                .thenReturn(Optional.of(evento));

        service.marcarPublicado(evento.getId(), token);

        assertEquals(OutboxEvent.PUBLICADO, evento.getStatus());
        verify(settlementBatchRepository, never())
                .updateStatusByOutboxEventId(any(), anyString());
    }

    @Test
    void callbackDeWorkerAnteriorNaoPodePublicarEventoReservadoNovamente() {
        OutboxEvent evento = evento(OutboxEvent.PROCESSANDO, 3);
        UUID currentToken = UUID.randomUUID();
        evento.setLeaseToken(currentToken);
        evento.setLeaseUntil(LocalDateTime.now().plusSeconds(20));
        when(outboxRepository.buscarPorIdComBloqueio(evento.getId()))
                .thenReturn(Optional.of(evento));

        assertThrows(
                IllegalStateException.class,
                () -> service.marcarPublicado(evento.getId(), UUID.randomUUID()));

        assertEquals(OutboxEvent.PROCESSANDO, evento.getStatus());
        assertEquals(currentToken, evento.getLeaseToken());
        verify(outboxRepository, never()).save(evento);
        verify(attemptRepository, never()).save(any(OutboxEventAttempt.class));
    }

    @Test
    void callbackQueChegaAposExpiracaoNaoConfirmaPublicacao() {
        OutboxEvent evento = evento(OutboxEvent.PROCESSANDO, 1);
        UUID token = UUID.randomUUID();
        evento.setLeaseToken(token);
        evento.setLeaseUntil(LocalDateTime.now().minusNanos(1));
        when(outboxRepository.buscarPorIdComBloqueio(evento.getId()))
                .thenReturn(Optional.of(evento));

        assertThrows(
                IllegalStateException.class,
                () -> service.marcarPublicado(evento.getId(), token));

        assertEquals(OutboxEvent.PROCESSANDO, evento.getStatus());
        verify(outboxRepository, never()).save(evento);
    }

    @Test
    void reageFalhaComBackoffEEncerraLease() {
        OutboxEvent evento = evento(OutboxEvent.PROCESSANDO, 2);
        UUID token = lease(evento);
        LocalDateTime antes = LocalDateTime.now();
        when(outboxRepository.buscarPorIdComBloqueio(evento.getId()))
                .thenReturn(Optional.of(evento));

        service.reagendar(evento.getId(), token, "TimeoutException");

        assertEquals(OutboxEvent.PENDENTE, evento.getStatus());
        assertEquals("TimeoutException", evento.getLastError());
        assertFalse(evento.getAvailableAt().isBefore(antes.plusSeconds(9)));
        assertNull(evento.getLeaseToken());
        assertNull(evento.getLeaseUntil());
        verify(attemptRepository).save(any(OutboxEventAttempt.class));
    }

    @Test
    void rejeitaAgendamentoComLeaseAntigoSemAlterarEstado() {
        OutboxEvent evento = evento(OutboxEvent.PROCESSANDO, 1);
        lease(evento);
        when(outboxRepository.buscarPorIdComBloqueio(evento.getId()))
                .thenReturn(Optional.of(evento));

        assertThrows(
                IllegalStateException.class,
                () -> service.reagendar(evento.getId(), UUID.randomUUID(), "Timeout"));

        assertEquals(OutboxEvent.PROCESSANDO, evento.getStatus());
        verify(outboxRepository, never()).save(evento);
    }

    @Test
    void enviaTentativaLimiteParaDeadLetter() {
        OutboxEvent evento = evento(OutboxEvent.PROCESSANDO, 12);
        evento.setEventType(LedgerSettlementEventPublisher.BATCH_EVENT_TYPE);
        UUID token = lease(evento);
        when(outboxRepository.buscarPorIdComBloqueio(evento.getId()))
                .thenReturn(Optional.of(evento));
        when(settlementBatchRepository.updateStatusByOutboxEventId(
                evento.getId(), LedgerSettlementBatch.FALHA_FINAL))
                .thenReturn(1);

        service.reagendar(evento.getId(), token, "BrokerUnavailable");

        assertEquals(OutboxEvent.DEAD_LETTER, evento.getStatus());
        assertNotNull(evento.getDeadLetteredAt());
        assertEquals("BrokerUnavailable", evento.getLastError());
        assertNull(evento.getLeaseToken());
        ArgumentCaptor<OutboxEventAttempt> audit =
                ArgumentCaptor.forClass(OutboxEventAttempt.class);
        verify(attemptRepository).save(audit.capture());
        assertEquals(OutboxEventAttempt.DEAD_LETTERED, audit.getValue().getOutcome());
        assertEquals("BrokerUnavailable", audit.getValue().getDetail());
        verify(settlementBatchRepository).updateStatusByOutboxEventId(
                evento.getId(), LedgerSettlementBatch.FALHA_FINAL);
    }

    @Test
    void reprocessamentoRastreiaOperadorEIniciaNovaGeracao() {
        OutboxEvent evento = evento(OutboxEvent.DEAD_LETTER, 12);
        evento.setEventType(LedgerSettlementEventPublisher.BATCH_EVENT_TYPE);
        evento.setDeadLetteredAt(LocalDateTime.now().minusMinutes(1));
        evento.setLastError("BrokerUnavailable");
        evento.setReplayCount(1);
        when(outboxRepository.buscarPorIdComBloqueio(evento.getId()))
                .thenReturn(Optional.of(evento));
        when(settlementBatchRepository.updateStatusByOutboxEventId(
                evento.getId(), LedgerSettlementBatch.ENFILEIRADO))
                .thenReturn(1);

        OutboxEvent replayed = service.reprocessar(
                evento.getId(), "ops-user-42", "Broker saudável novamente");

        assertEquals(OutboxEvent.PENDENTE, replayed.getStatus());
        assertEquals(0, replayed.getAttempts());
        assertEquals(2, replayed.getReplayCount());
        assertNull(replayed.getDeadLetteredAt());
        assertNull(replayed.getLastError());
        ArgumentCaptor<OutboxEventAttempt> audit =
                ArgumentCaptor.forClass(OutboxEventAttempt.class);
        verify(attemptRepository).save(audit.capture());
        assertEquals(OutboxEventAttempt.REPLAYED, audit.getValue().getOutcome());
        assertEquals("ops-user-42", audit.getValue().getActorId());
        assertEquals("Broker saudável novamente", audit.getValue().getDetail());
        verify(settlementBatchRepository).updateStatusByOutboxEventId(
                evento.getId(), LedgerSettlementBatch.ENFILEIRADO);
    }

    @Test
    void replayExigeEventoDeadLetterOperadorEMotivo() {
        OutboxEvent evento = evento(OutboxEvent.PENDENTE, 0);
        when(outboxRepository.buscarPorIdComBloqueio(evento.getId()))
                .thenReturn(Optional.of(evento));

        assertThrows(IllegalStateException.class, () -> service.reprocessar(
                evento.getId(), "ops", "motivo"));
        assertThrows(IllegalArgumentException.class, () -> service.reprocessar(
                evento.getId(), " ", "motivo"));
        assertThrows(IllegalArgumentException.class, () -> service.reprocessar(
                evento.getId(), "ops", " "));
        verify(outboxRepository, never()).save(evento);
    }

    @Test
    void historicoEResumoAgregamEstadoOperacionalDaOutbox() {
        UUID id = UUID.randomUUID();
        OutboxEventAttempt attempt = new OutboxEventAttempt();
        when(outboxRepository.existsById(id)).thenReturn(true);
        when(attemptRepository.findByEventIdOrderByIdAsc(id))
                .thenReturn(List.of(attempt));
        when(outboxRepository.countByStatus(OutboxEvent.PENDENTE)).thenReturn(2L);
        when(outboxRepository.countByStatus(OutboxEvent.PROCESSANDO)).thenReturn(1L);
        when(outboxRepository.countByStatus(OutboxEvent.PUBLICADO)).thenReturn(10L);
        when(outboxRepository.countByStatus(OutboxEvent.DEAD_LETTER)).thenReturn(3L);

        assertEquals(List.of(attempt), service.historico(id));
        OutboxQueueSnapshot summary = service.resumoFila();
        assertEquals(16, summary.total());
        assertTrue(summary.hasUndeliveredEvents());
    }

    @Test
    void resumoSemPendenciasNaoMarcaEventosNaoEntregues() {
        when(outboxRepository.countByStatus(anyString())).thenReturn(0L);

        OutboxQueueSnapshot summary = service.resumoFila();

        assertEquals(0, summary.total());
        assertFalse(summary.hasUndeliveredEvents());
    }

    @Test
    void historicoRejeitaEventoInexistente() {
        UUID id = UUID.randomUUID();
        when(outboxRepository.existsById(id)).thenReturn(false);

        assertThrows(IllegalStateException.class, () -> service.historico(id));
    }

    @Test
    void listagemDeadLetterTemLimiteEOrdenacaoDeterministicos() {
        List<OutboxEvent> events = List.of(evento(OutboxEvent.DEAD_LETTER, 12));
        when(outboxRepository.findByStatusOrderByDeadLetteredAtAsc(
                anyString(), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(events));

        assertEquals(events, service.listarDeadLetters(25));
        verify(outboxRepository).findByStatusOrderByDeadLetteredAtAsc(
                OutboxEvent.DEAD_LETTER, PageRequest.of(0, 25));
        assertThrows(IllegalArgumentException.class, () -> service.listarDeadLetters(0));
        assertThrows(IllegalArgumentException.class, () -> service.listarDeadLetters(501));
    }

    @Test
    void erroDeTentativaLongoETruncadoAntesDaPersistencia() {
        OutboxEvent evento = evento(OutboxEvent.PROCESSANDO, 1);
        UUID token = lease(evento);
        when(outboxRepository.buscarPorIdComBloqueio(evento.getId()))
                .thenReturn(Optional.of(evento));

        service.reagendar(evento.getId(), token, "x".repeat(800));

        assertEquals(500, evento.getLastError().length());
        ArgumentCaptor<OutboxEventAttempt> audit =
                ArgumentCaptor.forClass(OutboxEventAttempt.class);
        verify(attemptRepository).save(audit.capture());
        assertEquals(500, audit.getValue().getDetail().length());
    }

    @Test
    void eventoAusenteELeaseSemTokenSaoRejeitados() {
        UUID absent = UUID.randomUUID();
        when(outboxRepository.buscarPorIdComBloqueio(absent))
                .thenReturn(Optional.empty());
        assertThrows(IllegalStateException.class,
                () -> service.marcarPublicado(absent, UUID.randomUUID()));
        assertThrows(IllegalArgumentException.class,
                () -> service.marcarPublicado(null, UUID.randomUUID()));

        OutboxEvent event = evento(OutboxEvent.PROCESSANDO, 1);
        event.setLeaseUntil(LocalDateTime.now().plusSeconds(20));
        when(outboxRepository.buscarPorIdComBloqueio(event.getId()))
                .thenReturn(Optional.of(event));
        assertThrows(IllegalStateException.class,
                () -> service.marcarPublicado(event.getId(), null));
    }

    private OutboxEvent evento(String status, int attempts) {
        OutboxEvent event = new OutboxEvent();
        event.setId(UUID.randomUUID());
        event.setStatus(status);
        event.setAttempts(attempts);
        event.setReplayCount(0);
        event.setAvailableAt(LocalDateTime.now());
        return event;
    }

    private UUID lease(OutboxEvent event) {
        UUID token = UUID.randomUUID();
        event.setLeaseToken(token);
        event.setLeaseUntil(LocalDateTime.now().plusSeconds(30));
        return token;
    }
}

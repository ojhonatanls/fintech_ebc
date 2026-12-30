// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LedgerSettlementBatchServiceTest {

    private static final LocalDate DATA_REFERENCIA = LocalDate.of(2026, 12, 11);

    @Mock
    private TransacaoRepository transacaoRepository;

    @Mock
    private LancamentoContabilRepository lancamentoRepository;

    @Mock
    private LedgerSettlementBatchRepository batchRepository;

    @Mock
    private LedgerSettlementBatchItemRepository itemRepository;

    @Mock
    private LedgerSettlementEventPublisher eventPublisher;

    @InjectMocks
    private LedgerSettlementBatchService service;

    @Test
    void persisteResumoDoDiaEPublicaEventoConsumivelPeloWorker() {
        List<Transacao> transacoes = List.of(
                transacao(41L, "PIX", "12.50", 10, 15),
                transacao(42L, "TRANSFERENCIA", "7.25", 11, 20));
        OutboxEvent evento = new OutboxEvent();
        evento.setId(UUID.randomUUID());
        LedgerSettlementEventPublisher.SettlementBatch lote = lote();
        AtomicReference<List<LedgerSettlementEventPublisher.SettlementEntry>> capturedEntries =
                new AtomicReference<>();
        when(batchRepository.findByReferenceDate(DATA_REFERENCIA))
                .thenReturn(Optional.empty());
        when(transacaoRepository.buscarParaConciliacaoDiaria(
            List.of(
                    "PIX",
                    "TRANSFERENCIA",
                    "COMPRA_CARTAO_CREDITO",
                    "COMPRA_CARTAO_DEBITO"),
                "CONCLUIDA",
                DATA_REFERENCIA.atStartOfDay(),
                DATA_REFERENCIA.plusDays(1).atStartOfDay()))
                .thenReturn(transacoes);
        when(lancamentoRepository.findByTransacaoIdInOrderByTransacaoIdAscIdAsc(
                List.of(41L, 42L)))
                .thenReturn(lancamentosEquilibrados(transacoes));
        when(eventPublisher.prepareBatch(
                eq("EBC-SETTLE-20261211"), eq(DATA_REFERENCIA), anyCollection()))
                .thenAnswer(invocation -> {
                    Collection<LedgerSettlementEventPublisher.SettlementEntry> entries =
                            invocation.getArgument(2);
                    capturedEntries.set(List.copyOf(entries));
                    return lote;
                });
        when(eventPublisher.publishBatch(lote)).thenReturn(evento);
        when(batchRepository.save(any(LedgerSettlementBatch.class)))
                .thenAnswer(invocation -> {
                    LedgerSettlementBatch registro = invocation.getArgument(0);
                    registro.setId(77L);
                    return registro;
                });
        when(itemRepository.saveAll(anyCollection()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        service.setClock(java.time.Clock.fixed(
                java.time.Instant.parse("2026-12-12T05:10:00Z"),
                java.time.ZoneId.of("America/Sao_Paulo")));

        Optional<LedgerSettlementBatch> resultado = service.processarData(DATA_REFERENCIA);

        assertTrue(resultado.isPresent());
        assertEquals("EBC-SETTLE-20261211", resultado.get().getBatchId());
        assertEquals(2, resultado.get().getTransactionCount());
        assertEquals(new BigDecimal("19.75"), resultado.get().getSettledVolume());
        assertEquals(lote.sourceDigest(), resultado.get().getSourceDigest());
        assertEquals(evento.getId(), resultado.get().getOutboxEventId());
        assertEquals(LedgerSettlementBatch.ENFILEIRADO, resultado.get().getStatus());

        verify(eventPublisher).prepareBatch(
                eq("EBC-SETTLE-20261211"), eq(DATA_REFERENCIA), anyCollection());
        assertEquals(2, capturedEntries.get().size());
        assertEquals("PIX", capturedEntries.get().stream()
                .filter(entry -> "41".equals(entry.transactionId()))
                .findFirst().orElseThrow().rail());
        assertEquals("TED", capturedEntries.get().stream()
                .filter(entry -> "42".equals(entry.transactionId()))
                .findFirst().orElseThrow().rail());
        verify(eventPublisher).publishBatch(lote);
        verify(batchRepository).save(any(LedgerSettlementBatch.class));
        verify(itemRepository).saveAll(anyCollection());
    }

    @Test
    void incluiCapturaCartaoNoLoteComDigestEPartidaDobradaDeContasContabeis() {
        String riskDigest = "d".repeat(64);
        Transacao card = transacao(43L, "COMPRA_CARTAO_CREDITO", "0.01", 23, 59);
        card.setContaDestinoId(null);
        card.setCartaoId(81L);
        card.setRiskAssessmentDigest(riskDigest);
        OutboxEvent evento = new OutboxEvent();
        evento.setId(UUID.randomUUID());
        LedgerSettlementEventPublisher.SettlementBatch lote =
                new LedgerSettlementEventPublisher.SettlementBatch(
                        "EBC-SETTLE-20261211",
                        DATA_REFERENCIA,
                        List.of(new LedgerSettlementEventPublisher.SettlementEntry(
                                "43",
                                "CARD",
                                new BigDecimal("0.01"),
                                DATA_REFERENCIA.atTime(23, 59),
                                riskDigest)),
                        List.of(),
                        1,
                        new BigDecimal("0.01"),
                        "e".repeat(64),
                        43L);
        AtomicReference<List<LedgerSettlementEventPublisher.SettlementEntry>> entries =
                new AtomicReference<>();
        AtomicReference<List<LedgerSettlementBatchItem>> savedItems =
                new AtomicReference<>();
        when(batchRepository.findByReferenceDate(DATA_REFERENCIA))
                .thenReturn(Optional.empty());
        when(transacaoRepository.buscarParaConciliacaoDiaria(
                any(), any(), any(), any())).thenReturn(List.of(card));
        LancamentoContabil debit = lancamento(card, "DEBITO", null, "0.01");
        debit.setContaContabil("CARTAO_A_RECEBER");
        LancamentoContabil credit = lancamento(card, "CREDITO", null, "0.01");
        credit.setContaContabil("EMISSORES_CARTAO_A_PAGAR");
        when(lancamentoRepository.findByTransacaoIdInOrderByTransacaoIdAscIdAsc(
                List.of(43L))).thenReturn(List.of(debit, credit));
        when(eventPublisher.prepareBatch(any(), eq(DATA_REFERENCIA), anyCollection()))
                .thenAnswer(invocation -> {
                    entries.set(List.copyOf(invocation.getArgument(2)));
                    return lote;
                });
        when(eventPublisher.publishBatch(lote)).thenReturn(evento);
        when(batchRepository.save(any(LedgerSettlementBatch.class)))
                .thenAnswer(invocation -> {
                    LedgerSettlementBatch batch = invocation.getArgument(0);
                    batch.setId(88L);
                    return batch;
                });
        when(itemRepository.saveAll(anyCollection())).thenAnswer(invocation -> {
            List<LedgerSettlementBatchItem> items = invocation.getArgument(0);
            savedItems.set(List.copyOf(items));
            return items;
        });

        Optional<LedgerSettlementBatch> result = service.processarData(DATA_REFERENCIA);

        assertTrue(result.isPresent());
        assertEquals("CARD", entries.get().get(0).rail());
        assertEquals(riskDigest, entries.get().get(0).riskAssessmentDigest());
        assertEquals(new BigDecimal("0.01"), entries.get().get(0).amount());
        assertEquals("CARD", savedItems.get().get(0).getRail());
        assertEquals(riskDigest, savedItems.get().get(0).getRiskAssessmentDigest());
        assertEquals(new BigDecimal("0.01"), result.get().getSettledVolume());
    }

    @Test
    void naoLiquidaCartaoQuandoContaDeCompensacaoNaoFechaOsCentavos() {
        Transacao card = transacao(44L, "COMPRA_CARTAO_CREDITO", "0.01", 12, 0);
        card.setContaDestinoId(null);
        card.setCartaoId(82L);
        when(batchRepository.findByReferenceDate(DATA_REFERENCIA))
                .thenReturn(Optional.empty());
        when(transacaoRepository.buscarParaConciliacaoDiaria(
                any(), any(), any(), any())).thenReturn(List.of(card));
        LancamentoContabil debit = lancamento(card, "DEBITO", null, "0.01");
        debit.setContaContabil("CARTAO_A_RECEBER");
        LancamentoContabil credit = lancamento(card, "CREDITO", null, "0.02");
        credit.setContaContabil("EMISSORES_CARTAO_A_PAGAR");
        when(lancamentoRepository.findByTransacaoIdInOrderByTransacaoIdAscIdAsc(
                List.of(44L))).thenReturn(List.of(debit, credit));

        assertThrows(
                IllegalStateException.class,
                () -> service.processarData(DATA_REFERENCIA));

        verify(eventPublisher, never()).prepareBatch(any(), any(), anyCollection());
        verify(batchRepository, never()).save(any(LedgerSettlementBatch.class));
    }

    @Test
    void dataJaPublicadaRetornaRegistroSemReemitirEvento() {
        LedgerSettlementBatch existente = new LedgerSettlementBatch();
        existente.setBatchId("EBC-SETTLE-20261211");
        existente.setReferenceDate(DATA_REFERENCIA);
        when(batchRepository.findByReferenceDate(DATA_REFERENCIA))
                .thenReturn(Optional.of(existente));

        Optional<LedgerSettlementBatch> resultado = service.processarData(DATA_REFERENCIA);

        assertTrue(resultado.isPresent());
        assertEquals(existente, resultado.get());
        verify(transacaoRepository, never()).buscarParaConciliacaoDiaria(
                any(), any(), any(), any());
        verify(eventPublisher, never()).publishBatch(any(
                LedgerSettlementEventPublisher.SettlementBatch.class));
    }

    @Test
    void dataSemOperacoesConcluidasNaoCriaLoteVazio() {
        when(batchRepository.findByReferenceDate(DATA_REFERENCIA))
                .thenReturn(Optional.empty());
        when(transacaoRepository.buscarParaConciliacaoDiaria(
                any(), any(), any(), any())).thenReturn(List.of());

        Optional<LedgerSettlementBatch> resultado = service.processarData(DATA_REFERENCIA);

        assertFalse(resultado.isPresent());
        verify(eventPublisher, never()).prepareBatch(any(), any(), anyCollection());
        verify(batchRepository, never()).save(any(LedgerSettlementBatch.class));
    }

    @Test
    void falhaAoEnfileirarNaoDeixaResumoParcialPersistido() {
        OutboxEvent evento = new OutboxEvent();
        evento.setId(UUID.randomUUID());
        LedgerSettlementEventPublisher.SettlementBatch lote = lote();
        when(batchRepository.findByReferenceDate(DATA_REFERENCIA))
                .thenReturn(Optional.empty());
        when(transacaoRepository.buscarParaConciliacaoDiaria(
                any(), any(), any(), any()))
                .thenReturn(List.of(transacao(41L, "PIX", "12.50", 10, 15)));
        when(lancamentoRepository.findByTransacaoIdInOrderByTransacaoIdAscIdAsc(
                List.of(41L)))
                .thenReturn(lancamentosEquilibrados(
                        List.of(transacao(41L, "PIX", "12.50", 10, 15))));
        when(eventPublisher.prepareBatch(any(), any(), anyCollection())).thenReturn(lote);
        when(eventPublisher.publishBatch(lote))
                .thenThrow(new IllegalStateException("outbox indisponivel"));

        assertThrows(IllegalStateException.class, () -> service.processarData(DATA_REFERENCIA));

        verify(batchRepository, never()).save(any(LedgerSettlementBatch.class));
    }

    @Test
    void naoPublicaLoteQuandoLancamentosContabeisNaoEquilibramTransacao() {
        Transacao transacao = transacao(41L, "PIX", "12.50", 10, 15);
        when(batchRepository.findByReferenceDate(DATA_REFERENCIA))
                .thenReturn(Optional.empty());
        when(transacaoRepository.buscarParaConciliacaoDiaria(
                any(), any(), any(), any()))
                .thenReturn(List.of(transacao));
        when(lancamentoRepository.findByTransacaoIdInOrderByTransacaoIdAscIdAsc(
                List.of(41L)))
                .thenReturn(List.of(
                        lancamento(transacao, "DEBITO",
                                transacao.getContaOrigemId(), "12.50"),
                        lancamento(transacao, "CREDITO",
                                transacao.getContaDestinoId(), "12.49")));

        assertThrows(IllegalStateException.class, () -> service.processarData(DATA_REFERENCIA));

        verify(eventPublisher, never()).prepareBatch(any(), any(), anyCollection());
        verify(batchRepository, never()).save(any(LedgerSettlementBatch.class));
    }

    @Test
    void naoPublicaLoteQuandoTransacaoNaoPossuiLancamentosContabeis() {
        Transacao transacao = transacao(41L, "PIX", "12.50", 10, 15);
        when(batchRepository.findByReferenceDate(DATA_REFERENCIA))
                .thenReturn(Optional.empty());
        when(transacaoRepository.buscarParaConciliacaoDiaria(
                any(), any(), any(), any()))
                .thenReturn(List.of(transacao));
        when(lancamentoRepository.findByTransacaoIdInOrderByTransacaoIdAscIdAsc(
                List.of(41L)))
                .thenReturn(List.of());

        assertThrows(IllegalStateException.class, () -> service.processarData(DATA_REFERENCIA));

        verify(eventPublisher, never()).prepareBatch(any(), any(), anyCollection());
        verify(batchRepository, never()).save(any(LedgerSettlementBatch.class));
    }

    @Test
    void agendaSempreOFechamentoDaDataLocalAnterior() {
        service.setClock(java.time.Clock.fixed(
                java.time.Instant.parse("2026-12-12T05:10:00Z"),
                java.time.ZoneId.of("America/Sao_Paulo")));
        when(batchRepository.findByReferenceDate(LocalDate.of(2026, 12, 11)))
                .thenReturn(Optional.empty());
        when(transacaoRepository.buscarParaConciliacaoDiaria(
                any(), any(), any(), any())).thenReturn(List.of());

        service.publicarLoteDoDiaAnterior();

        verify(transacaoRepository).buscarParaConciliacaoDiaria(
                eq(List.of(
                        "PIX",
                        "TRANSFERENCIA",
                        "COMPRA_CARTAO_CREDITO",
                        "COMPRA_CARTAO_DEBITO")),
                eq("CONCLUIDA"),
                eq(LocalDate.of(2026, 12, 11).atStartOfDay()),
                eq(LocalDate.of(2026, 12, 12).atStartOfDay()));
    }

    private LedgerSettlementEventPublisher.SettlementBatch lote() {
        return new LedgerSettlementEventPublisher.SettlementBatch(
                "EBC-SETTLE-20261211",
                DATA_REFERENCIA,
                List.of(
                        new LedgerSettlementEventPublisher.SettlementEntry(
                                "41", "PIX", new BigDecimal("12.50"),
                                DATA_REFERENCIA.atTime(10, 15)),
                        new LedgerSettlementEventPublisher.SettlementEntry(
                                "42", "TED", new BigDecimal("7.25"),
                                DATA_REFERENCIA.atTime(11, 20))),
                List.of(),
                2,
                new BigDecimal("19.75"),
                "a".repeat(64),
                41L);
    }

    private Transacao transacao(
            Long id,
            String tipo,
            String valor,
            int hora,
            int minuto) {
        Transacao transacao = new Transacao();
        transacao.setId(id);
        transacao.setTipo(tipo);
        transacao.setStatus("CONCLUIDA");
        transacao.setValor(new BigDecimal(valor));
        transacao.setCriadoEm(DATA_REFERENCIA.atTime(hora, minuto));
        transacao.setContaOrigemId(id + 100);
        transacao.setContaDestinoId(id + 200);
        return transacao;
    }

    private List<LancamentoContabil> lancamentosEquilibrados(
            List<Transacao> transacoes) {
        return transacoes.stream()
                .flatMap(transacao -> List.of(
                        lancamento(
                                transacao,
                                "DEBITO",
                                transacao.getContaOrigemId(),
                                transacao.getValor().toPlainString()),
                        lancamento(
                                transacao,
                                "CREDITO",
                                transacao.getContaDestinoId(),
                                transacao.getValor().toPlainString()))
                        .stream())
                .toList();
    }

    private LancamentoContabil lancamento(
            Transacao transacao,
            String lado,
            Long contaId,
            String valor) {
        LancamentoContabil lancamento = new LancamentoContabil();
        lancamento.setTransacaoId(transacao.getId());
        lancamento.setContaId(contaId);
        lancamento.setLado(lado);
        lancamento.setValor(new BigDecimal(valor));
        lancamento.setCriadoEm(transacao.getCriadoEm());
        return lancamento;
    }
}

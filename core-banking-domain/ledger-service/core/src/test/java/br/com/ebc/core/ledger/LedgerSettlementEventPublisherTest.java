// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import br.com.ebc.core.transacao.Transacao;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyLong;

@ExtendWith(MockitoExtension.class)
class LedgerSettlementEventPublisherTest {

    @Mock
    private OutboxEventService outboxEventService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void publicaEventoDaOutboxNoFormatoConsumidoPeloWorker() throws Exception {
        LedgerSettlementEventPublisher publisher = publisher();
        Transacao transacao = transaction(
                91L,
                "PIX",
                "CONCLUIDA",
                "15.20",
                LocalDateTime.of(2026, 12, 4, 10, 30));
        when(outboxEventService.enfileirar(anyString(), anyLong(), anyString()))
                .thenReturn(new OutboxEvent());

        publisher.publish(transacao);

        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(outboxEventService).enfileirar(
                eq(LedgerSettlementEventPublisher.TRANSACTION_EVENT_TYPE),
                eq(91L),
                payload.capture());
        JsonNode event = objectMapper.readTree(payload.getValue());
        assertEquals("1.0", event.get("schemaVersion").asText());
        assertEquals("LEDGER_SETTLEMENT_V1", event.get("eventType").asText());
        assertEquals("91", event.get("transaction_id").asText());
        assertEquals("PIX", event.get("rail").asText());
        assertEquals("15.20", event.get("amount").asText());
        assertEquals("2026-12-04T10:30", event.get("settled_at").asText());
        assertEquals("2026-12-04", event.get("reference_date").asText());
        assertTrue(event.get("sourceDigest").asText().matches("[0-9a-f]{64}"));
    }

    @Test
    void serializaLoteComTotaisPorModalidadeEDigestCanonico() throws Exception {
        LedgerSettlementEventPublisher publisher = publisher();
        LocalDate referenceDate = LocalDate.of(2026, 12, 4);
        List<LedgerSettlementEventPublisher.SettlementEntry> entries = List.of(
                entry("20", "TED", "75.50", referenceDate.atTime(11, 0)),
                entry("10", "PIX", "100.00", referenceDate.atTime(10, 0)),
                entry("30", "PIX", "24.50", referenceDate.atTime(12, 0)),
                entry("40", "CARD", "0.01", referenceDate.atTime(13, 0), "a".repeat(64)));

        LedgerSettlementEventPublisher.SettlementBatch batch =
                publisher.prepareBatch("EBC-SETTLE-20261204", referenceDate, entries);
        Map<String, Object> payload = batch.asMap();

        assertEquals(4, batch.transactionCount());
        assertEquals(new BigDecimal("200.01"), batch.settledVolume());
        assertEquals(10L, batch.aggregateId());
        assertEquals(3, batch.rails().size());
        assertEquals("EBC-SETTLE-20261204", payload.get("batch_id"));
        assertEquals("LEDGER_SETTLEMENT_BATCH_V1", payload.get("eventType"));
        assertEquals(4, ((List<?>) payload.get("transactions")).size());
        JsonNode json = objectMapper.readTree(objectMapper.writeValueAsString(payload));
        assertEquals("0.01", json.get("rails").get(0).get("settledVolume").asText());
        assertEquals("124.50", json.get("rails").get(1).get("settledVolume").asText());
        JsonNode card = json.get("transactions").get(3);
        assertEquals("CARD", card.get("rail").asText());
        assertEquals("a".repeat(64), card.get("risk_assessment_digest").asText());
        assertEquals(
                sha256(
                        "10|PIX|100.00|2026-12-04T10:00\n"
                                + "20|TED|75.50|2026-12-04T11:00\n"
                                + "30|PIX|24.50|2026-12-04T12:00\n"
                                + "40|CARD|0.01|2026-12-04T13:00|risk:" + "a".repeat(64)),
                batch.sourceDigest());
    }

    @Test
    void publicaCompraCartaoComDigestDeRiscoERecusaModalidadeDesconhecida() throws Exception {
        LedgerSettlementEventPublisher publisher = publisher();
        Transacao card = transaction(
                92L,
                "COMPRA_CARTAO_CREDITO",
                "CONCLUIDA",
                "0.01",
                LocalDateTime.of(2026, 12, 4, 23, 59));
        card.setRiskAssessmentDigest("b".repeat(64));
        when(outboxEventService.enfileirar(anyString(), anyLong(), anyString()))
                .thenReturn(new OutboxEvent());

        publisher.publish(card);

        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(outboxEventService).enfileirar(
                eq(LedgerSettlementEventPublisher.TRANSACTION_EVENT_TYPE),
                eq(92L),
                payload.capture());
        JsonNode event = objectMapper.readTree(payload.getValue());
        assertEquals("CARD", event.get("rail").asText());
        assertEquals("0.01", event.get("amount").asText());
        assertEquals("b".repeat(64), event.get("risk_assessment_digest").asText());
        assertEquals(
                sha256("92|CARD|0.01|2026-12-04T23:59|risk:" + "b".repeat(64)),
                event.get("sourceDigest").asText());

        Transacao legacyCard = transaction(
                93L,
                "COMPRA_CARTAO_CREDITO",
                "CONCLUIDA",
                "10.00",
                LocalDateTime.of(2026, 12, 4, 23, 59));
        assertThrows(
                IllegalArgumentException.class,
                () -> publisher.publish(legacyCard, "CASH"));
    }

    @Test
    void enfileiraLoteComPrimeiraTransacaoComoAggregate() {
        LedgerSettlementEventPublisher publisher = publisher();
        LocalDate referenceDate = LocalDate.of(2026, 12, 4);
        when(outboxEventService.enfileirar(anyString(), anyLong(), anyString()))
                .thenReturn(new OutboxEvent());

        publisher.publishBatch(
                "EBC-SETTLE-01",
                referenceDate,
                List.of(
                        entry("81", "PIX", "12.00", referenceDate.atTime(10, 0)),
                        entry("80", "PIX", "13.00", referenceDate.atTime(9, 0))));

        verify(outboxEventService).enfileirar(
                eq(LedgerSettlementEventPublisher.BATCH_EVENT_TYPE),
                eq(80L),
                anyString());
    }

    @Test
    void rejeitaEstadosRailDatasDuplicadasEValoresInvalidos() {
        LedgerSettlementEventPublisher publisher = publisher();
        LocalDate referenceDate = LocalDate.of(2026, 12, 4);

        assertThrows(IllegalArgumentException.class, () -> publisher.publish(
                transaction(
                        40L,
                        "PIX",
                        "PENDENTE",
                        "10.00",
                        referenceDate.atTime(10, 0))));
        assertThrows(IllegalArgumentException.class, () -> publisher.prepareBatch(
                "EBC-SETTLE-02",
                referenceDate,
                List.of(entry("1", "CASH", "10.00", referenceDate.atTime(10, 0)))));
        assertThrows(IllegalArgumentException.class, () -> publisher.prepareBatch(
                "EBC-SETTLE-03",
                referenceDate,
                List.of(entry("1", "PIX", "10.00", referenceDate.atTime(10, 0)),
                        entry("1", "TED", "10.00", referenceDate.atTime(10, 1)))));
        assertThrows(IllegalArgumentException.class, () -> publisher.prepareBatch(
                "EBC-SETTLE-04",
                referenceDate,
                List.of(entry("2", "PIX", "10.001", referenceDate.atTime(10, 0)))));
        assertThrows(IllegalArgumentException.class, () -> publisher.prepareBatch(
                "EBC-SETTLE-05",
                referenceDate,
                List.of(entry("3", "PIX", "10.00", referenceDate.plusDays(1).atTime(10, 0)))));
        assertThrows(IllegalArgumentException.class, () -> publisher.prepareBatch(
                "EBC-SETTLE-06",
                referenceDate,
                List.of(entry(
                        "4", "CARD", "0.01", referenceDate.atTime(10, 0), "BAD-DIGEST"))));
    }

    @Test
    void agregaLoteDeDezMilLiquidacoesSemPerderVolume() {
        LedgerSettlementEventPublisher publisher = publisher();
        LocalDate referenceDate = LocalDate.of(2026, 12, 4);
        LocalDateTime settledAt = referenceDate.atTime(10, 0);
        List<LedgerSettlementEventPublisher.SettlementEntry> entries =
                new ArrayList<>(10_000);
        for (int index = 1; index <= 10_000; index++) {
            entries.add(entry(
                    Integer.toString(index),
                    index % 2 == 0 ? "PIX" : "TED",
                    "0.01",
                    settledAt));
        }

        LedgerSettlementEventPublisher.SettlementBatch batch =
                publisher.prepareBatch("EBC-SETTLE-STRESS", referenceDate, entries);

        assertEquals(10_000, batch.transactionCount());
        assertEquals(new BigDecimal("100.00"), batch.settledVolume());
        assertEquals(5_000, batch.rails().get(0).transactionCount());
        assertEquals(5_000, batch.rails().get(1).transactionCount());
        assertEquals(64, batch.sourceDigest().length());
    }

    private LedgerSettlementEventPublisher publisher() {
        return new LedgerSettlementEventPublisher(
                outboxEventService,
                objectMapper);
    }

    private LedgerSettlementEventPublisher.SettlementEntry entry(
            String id,
            String rail,
            String amount,
            LocalDateTime settledAt) {
        return new LedgerSettlementEventPublisher.SettlementEntry(
                id,
                rail,
                new BigDecimal(amount),
                settledAt);
    }

    private LedgerSettlementEventPublisher.SettlementEntry entry(
            String id,
            String rail,
            String amount,
            LocalDateTime settledAt,
            String riskAssessmentDigest) {
        return new LedgerSettlementEventPublisher.SettlementEntry(
                id,
                rail,
                new BigDecimal(amount),
                settledAt,
                riskAssessmentDigest);
    }

    private String sha256(String value) throws Exception {
        byte[] bytes = MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte item : bytes) {
            result.append(Character.forDigit((item >> 4) & 0x0f, 16));
            result.append(Character.forDigit(item & 0x0f, 16));
        }
        return result.toString();
    }

    private Transacao transaction(
            Long id,
            String type,
            String status,
            String amount,
            LocalDateTime createdAt) {
        Transacao transacao = new Transacao();
        transacao.setId(id);
        transacao.setTipo(type);
        transacao.setStatus(status);
        transacao.setValor(new BigDecimal(amount));
        transacao.setCriadoEm(createdAt);
        return transacao;
    }
}

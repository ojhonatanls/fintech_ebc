// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.pix.engine;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PixMedRefundNotificationOrchestratorTest {

    private static final Instant FIXED_INSTANT =
            Instant.parse("2026-12-07T14:20:00Z");

    @Test
    void publicaContratoCompativelComODispatcherDeNotificacoes() {
        PixMedRefundNotificationOrchestrator orchestrator = orchestrator();
        AtomicInteger published = new AtomicInteger();
        PixMedRefundNotificationOrchestrator.RefundCaseResult result =
                orchestrator.processAndPublish(
                        request("MED-1001", "12.50",
                                PixMedRefundProcessor.RefundReason.FRAUD),
                        acceptedGateway(),
                        "customer-1001",
                        event -> published.incrementAndGet());

        Map<String, Object> event = result.event().asMap();
        Map<?, ?> payload = (Map<?, ?>) event.get("payload");
        assertEquals("1.0", event.get("schemaVersion"));
        assertEquals("PIX_MED_REFUND_STATUS_V1", event.get("eventType"));
        assertEquals("pix-med-refund:MED-1001", event.get("notificationId"));
        assertEquals("customer-1001", event.get("recipientId"));
        assertEquals(List.of("push", "email", "sms"), event.get("channels"));
        assertEquals("CRITICAL", event.get("priority"));
        assertEquals("PIX_MED_REFUND_STATUS", payload.get("event"));
        assertEquals("E2E-1001", payload.get("transactionId"));
        assertEquals("MED-1001", payload.get("refundId"));
        assertEquals("12.50", payload.get("amount"));
        assertEquals("ACCEPTED", payload.get("status"));
        assertEquals("FRAUD", payload.get("reason"));
        assertEquals("2026-12-07T14:20:00Z", payload.get("processedAt"));
        assertTrue(event.get("sourceDigest").toString().matches("[0-9a-f]{64}"));
        assertEquals(1, published.get());
        assertTrue(result.notificationPublished());
        assertEquals(
                PixMedRefundNotificationOrchestrator.RefundStage.EVENT_PUBLISHED,
                result.finalStage());
    }

    @Test
    void preservaFluxoSemPublicadorEAplicaCanaisPorEstadoEValor() {
        PixMedRefundNotificationOrchestrator orchestrator = orchestrator();
        PixMedRefundNotificationOrchestrator.RefundCaseResult processing =
                orchestrator.process(
                        request(
                                "MED-1002",
                                "450.00",
                                PixMedRefundProcessor.RefundReason.OPERATIONAL_FAILURE),
                        gateway(PixMedRefundProcessor.RefundStatus.PROCESSING),
                        "customer-1002");
        PixMedRefundNotificationOrchestrator.RefundCaseResult rejected =
                orchestrator.process(
                        request(
                                "MED-1003",
                                "6000.00",
                                PixMedRefundProcessor.RefundReason.OPERATIONAL_FAILURE),
                        gateway(PixMedRefundProcessor.RefundStatus.REJECTED),
                        "customer-1003");

        assertFalse(processing.notificationPublished());
        assertEquals(
                PixMedRefundNotificationOrchestrator.RefundStage.EVENT_READY,
                processing.finalStage());
        assertEquals(List.of("push"), processing.event().channels());
        assertEquals("NORMAL", processing.event().priority());
        assertEquals(
                List.of("push", "email", "sms", "webhook"),
                rejected.event().channels());
        assertEquals("CRITICAL", rejected.event().priority());
    }

    @Test
    void publicaStatusDevolvidoSemAlterarRespostaDoGateway() {
        PixMedRefundNotificationOrchestrator orchestrator = orchestrator();
        AtomicInteger calls = new AtomicInteger();
        PixMedRefundNotificationOrchestrator.RefundCaseResult result =
                orchestrator.processAndPublish(
                        request(
                                "MED-1004",
                                "10.00",
                                PixMedRefundProcessor.RefundReason.OPERATIONAL_FAILURE),
                        command -> {
                            calls.incrementAndGet();
                            return new PixMedRefundProcessor.RefundReceipt(
                                    command.refundId(),
                                    command.amount(),
                                    PixMedRefundProcessor.RefundStatus.COMPLETED,
                                    "PROTOCOL-1004");
                        },
                        "customer-1004",
                        event -> assertEquals("PROTOCOL-1004",
                                event.payload().protocol()));

        assertEquals(PixMedRefundProcessor.RefundStatus.COMPLETED, result.status());
        assertEquals("PROTOCOL-1004", result.protocol());
        assertEquals(1, calls.get());
    }

    @Test
    void validaDestinatarioEPropagaFalhaDaPublicacao() {
        PixMedRefundNotificationOrchestrator orchestrator = orchestrator();

        assertThrows(IllegalArgumentException.class, () -> orchestrator.process(
                request("MED-1005", "10.00",
                        PixMedRefundProcessor.RefundReason.FRAUD),
                acceptedGateway(),
                " "));
        assertThrows(IllegalStateException.class, () ->
                orchestrator.processAndPublish(
                        request("MED-1006", "10.00",
                                PixMedRefundProcessor.RefundReason.FRAUD),
                        acceptedGateway(),
                        "customer-1006",
                        event -> {
                            throw new IllegalStateException("broker indisponivel");
                        }));
    }

    @Test
    void resumeCincoMilDevolucoesConcorrentesComTotaisConsistentes() {
        int refundCount = 5_000;
        PixMedRefundNotificationOrchestrator orchestrator = orchestrator();
        ConcurrentLinkedQueue<PixMedRefundNotificationOrchestrator.RefundCaseResult>
                results = new ConcurrentLinkedQueue<>();
        AtomicInteger notifications = new AtomicInteger();

        IntStream.range(0, refundCount).parallel().forEach(index -> {
            String refundId = "MED-STRESS-" + index;
            PixMedRefundNotificationOrchestrator.RefundCaseResult result =
                    orchestrator.processAndPublish(
                            request(
                                    refundId,
                                    "0.01",
                                    PixMedRefundProcessor.RefundReason.OPERATIONAL_FAILURE),
                            acceptedGateway(),
                            "customer-" + index,
                            event -> notifications.incrementAndGet());
            if (!refundId.equals(result.refundId())
                    || !result.notificationPublished()) {
                throw new AssertionError(
                        "Falha na devolução concorrente " + refundId);
            }
            results.add(result);
        });

        PixMedRefundNotificationOrchestrator.RefundBatchSummary summary =
                orchestrator.summarize(new ArrayList<>(results));
        assertEquals(refundCount, summary.totalCount());
        assertEquals(new BigDecimal("50.00"), summary.totalAmount());
        assertEquals(refundCount, summary.notificationPublishedCount());
        assertEquals(refundCount, notifications.get());
        assertEquals(
                refundCount,
                summary.statusCounts().get("ACCEPTED"));
    }

    private PixMedRefundNotificationOrchestrator orchestrator() {
        return new PixMedRefundNotificationOrchestrator(
                new PixMedRefundProcessor(),
                Clock.fixed(FIXED_INSTANT, ZoneOffset.UTC));
    }

    private PixMedRefundProcessor.RefundRequest request(
            String refundId,
            String amount,
            PixMedRefundProcessor.RefundReason reason) {
        return new PixMedRefundProcessor.RefundRequest(
                "E2E-1001",
                refundId,
                new BigDecimal("10000.00"),
                new BigDecimal("20.00"),
                new BigDecimal(amount),
                reason,
                FIXED_INSTANT);
    }

    private PixMedRefundProcessor.RefundGateway acceptedGateway() {
        return gateway(PixMedRefundProcessor.RefundStatus.ACCEPTED);
    }

    private PixMedRefundProcessor.RefundGateway gateway(
            PixMedRefundProcessor.RefundStatus status) {
        return command -> new PixMedRefundProcessor.RefundReceipt(
                command.refundId(),
                command.amount(),
                status,
                "PROTOCOL-" + command.refundId());
    }
}

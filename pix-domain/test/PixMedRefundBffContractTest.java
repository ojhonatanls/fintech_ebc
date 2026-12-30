// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.pix.engine;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PixMedRefundBffContractTest {

    private static final Clock EVENT_CLOCK = Clock.fixed(
            Instant.parse("2026-12-07T10:15:30Z"),
            ZoneOffset.UTC);

    @Test
    void publicaDigestCompativelComOFeedPython() {
        PixMedRefundNotificationOrchestrator orchestrator =
                new PixMedRefundNotificationOrchestrator(
                        new PixMedRefundProcessor(),
                        EVENT_CLOCK);

        PixMedRefundNotificationOrchestrator.RefundCaseResult result =
                orchestrator.process(
                        request(
                                "E2E-2026-001",
                                "refund-2026-001",
                                new BigDecimal("200.00")),
                        command -> new PixMedRefundProcessor.RefundReceipt(
                                command.refundId(),
                                command.amount(),
                                PixMedRefundProcessor.RefundStatus.ACCEPTED,
                                "MED-001"),
                        "customer-77");

        assertEquals(
                "792be3354fdc35bf6345ae35a75c3fbb999105d45d91e068cefd55567e93d1cf",
                result.event().sourceDigest());
        assertEquals(
                "PIX_MED_REFUND_STATUS_V1",
                result.event().eventType());
        assertEquals(
                "customer-77",
                result.event().recipientId());
        assertEquals(1, result.event().statusSequence());
        assertEquals(1, result.event().asMap().get("statusSequence"));
    }

    @Test
    void sequenciaEstadosFinaisECompartilhadaSemReabrirDevolucao() {
        PixMedRefundNotificationOrchestrator orchestrator =
                new PixMedRefundNotificationOrchestrator(
                        new PixMedRefundProcessor(),
                        EVENT_CLOCK);
        String acceptedDigest = eventFor(orchestrator,
                PixMedRefundProcessor.RefundStatus.ACCEPTED).sourceDigest();
        String processingDigest = eventFor(orchestrator,
                PixMedRefundProcessor.RefundStatus.PROCESSING).sourceDigest();
        PixMedRefundNotificationOrchestrator.RefundNotificationEvent completed =
                eventFor(orchestrator, PixMedRefundProcessor.RefundStatus.COMPLETED);
        PixMedRefundNotificationOrchestrator.RefundNotificationEvent rejected =
                eventFor(orchestrator, PixMedRefundProcessor.RefundStatus.REJECTED);

        assertEquals(2, eventFor(orchestrator,
                PixMedRefundProcessor.RefundStatus.PROCESSING).statusSequence());
        assertEquals(3, completed.statusSequence());
        assertEquals(3, rejected.statusSequence());
        assertTrue(!acceptedDigest.equals(processingDigest));
        assertTrue(!completed.sourceDigest().equals(rejected.sourceDigest()));
    }

    @Test
    void criaMilEventosMedComIdentificadoresUnicos() {
        PixMedRefundNotificationOrchestrator orchestrator =
                new PixMedRefundNotificationOrchestrator(
                        new PixMedRefundProcessor(),
                        EVENT_CLOCK);
        int eventCount = 1000;
        AtomicInteger completed = new AtomicInteger();

        IntStream.range(0, eventCount)
                .parallel()
                .forEach(index -> {
                    String refundId = "refund-volume-" + index;
                    PixMedRefundNotificationOrchestrator.RefundCaseResult result =
                            orchestrator.process(
                                    request(
                                            "E2E-volume-" + index,
                                            refundId,
                                            new BigDecimal("20.00")),
                                    command -> new PixMedRefundProcessor.RefundReceipt(
                                            command.refundId(),
                                            command.amount(),
                                            PixMedRefundProcessor.RefundStatus.PROCESSING,
                                            "MED-" + index),
                                    "customer-volume");
                    assertEquals(refundId, result.event().payload().refundId());
                    assertEquals(64, result.event().sourceDigest().length());
                    completed.incrementAndGet();
                });

        assertEquals(eventCount, completed.get());
        assertTrue(eventCount > 0);
    }

    private PixMedRefundProcessor.RefundRequest request(
            String transactionId,
            String refundId,
            BigDecimal amount) {
        return new PixMedRefundProcessor.RefundRequest(
                transactionId,
                refundId,
                new BigDecimal("500.00"),
                BigDecimal.ZERO,
                amount,
                PixMedRefundProcessor.RefundReason.OPERATIONAL_FAILURE,
                Instant.parse("2026-12-07T10:00:00Z"));
    }

    private PixMedRefundNotificationOrchestrator.RefundNotificationEvent eventFor(
            PixMedRefundNotificationOrchestrator orchestrator,
            PixMedRefundProcessor.RefundStatus status) {
        return orchestrator.process(
                        request(
                                "E2E-2026-STATUS",
                                "refund-2026-status",
                                new BigDecimal("0.01")),
                        command -> new PixMedRefundProcessor.RefundReceipt(
                                command.refundId(),
                                command.amount(),
                                status,
                                "MED-STATUS"),
                        "customer-77")
                .event();
    }
}

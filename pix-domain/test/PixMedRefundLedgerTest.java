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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PixMedRefundLedgerTest {

    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-12-07T10:15:30Z"),
            ZoneOffset.UTC);

    @Test
    void registersOriginalAndCalculatesAvailableBalance() {
        PixMedRefundLedger ledger = new PixMedRefundLedger();

        PixMedRefundLedger.OriginalTransaction original =
                ledger.registerOriginal("E2E-001", money("250.00"));

        assertEquals(money("250.00"), original.originalAmount());
        assertEquals(money("0.00"), original.committedAmount());
        assertEquals(money("250.00"), original.remainingAmount());
        assertEquals(0, original.refundCount());
        assertNotNull(original.registeredAt());
        assertTrue(ledger.verifyAudit());
    }

    @Test
    void acceptsCompletedRefundEventProducedByTheLedgerFlow() {
        PixMedRefundLedger ledger = new PixMedRefundLedger();
        ledger.registerOriginal("E2E-001", money("100.00"));
        PixMedRefundProcessor processor = new PixMedRefundProcessor();
        PixMedRefundNotificationOrchestrator orchestrator =
                new PixMedRefundNotificationOrchestrator(processor, CLOCK);
        PixMedRefundProcessor.RefundCommand command =
                new PixMedRefundProcessor.RefundCommand(
                        "E2E-001",
                        "MED-LEDGER-001",
                        money("25.00"),
                        PixMedRefundProcessor.RefundReason.FRAUD,
                        CLOCK.instant());

        PixMedRefundNotificationOrchestrator.RefundNotificationEvent event =
                orchestrator.createCompletedEvent(
                        command,
                        "EBC-PIX-DEV-301",
                        "customer-7");
        PixMedRefundNotificationOrchestrator.RefundCaseResult result =
                new PixMedRefundNotificationOrchestrator.RefundCaseResult(
                        command.refundId(),
                        command.originalEndToEndId(),
                        command.amount(),
                        command.reason(),
                        PixMedRefundProcessor.RefundStatus.COMPLETED,
                        "EBC-PIX-DEV-301",
                        "customer-7",
                        event,
                        List.of(new PixMedRefundNotificationOrchestrator.RefundTransition(
                                PixMedRefundNotificationOrchestrator.RefundStage.VALIDATED,
                                PixMedRefundNotificationOrchestrator.RefundStage.COMPLETED,
                                "DEVOLUCAO_LEDGER_CONCLUIDA",
                                CLOCK.instant())),
                        true);
        PixMedRefundLedger.RefundPosition position = ledger.apply(result);

        assertEquals(PixMedRefundProcessor.RefundStatus.COMPLETED, position.status());
        assertEquals(money("25.00"), ledger.findOriginal("E2E-001").committedAmount());
        assertEquals(money("75.00"), ledger.findOriginal("E2E-001").remainingAmount());
        assertTrue(ledger.verifyAudit());
    }

    @Test
    void registeringSameOriginalIsIdempotentButAmountConflictIsRejected() {
        PixMedRefundLedger ledger = new PixMedRefundLedger();
        PixMedRefundLedger.OriginalTransaction first =
                ledger.registerOriginal("E2E-001", money("250.00"));

        PixMedRefundLedger.OriginalTransaction duplicate =
                ledger.registerOriginal("E2E-001", money("250.00"));

        assertEquals(first, duplicate);
        assertEquals(1, ledger.auditTrail().size());
        assertThrows(
                PixMedRefundLedger.RefundLedgerConflictException.class,
                () -> ledger.registerOriginal("E2E-001", money("251.00")));
    }

    @Test
    void registerOriginalValidatesIdentifiersAndCurrencyPrecision() {
        PixMedRefundLedger ledger = new PixMedRefundLedger();

        assertThrows(IllegalArgumentException.class,
                () -> ledger.registerOriginal(" ", money("10.00")));
        assertThrows(NullPointerException.class,
                () -> ledger.registerOriginal("E2E-001", null));
        assertThrows(IllegalArgumentException.class,
                () -> ledger.registerOriginal("E2E-001", money("0.00")));
        assertThrows(IllegalArgumentException.class,
                () -> ledger.registerOriginal("E2E-001", money("10.001")));
    }

    @Test
    void appliesRefundAndTracksCommittedAndRejectedAmounts() {
        PixMedRefundLedger ledger = new PixMedRefundLedger();
        ledger.registerOriginal("E2E-001", money("500.00"));

        PixMedRefundLedger.RefundPosition accepted =
                ledger.apply(result("E2E-001", "MED-001", "150.00",
                        PixMedRefundProcessor.RefundStatus.ACCEPTED, "P-001"));
        PixMedRefundLedger.RefundPosition rejected =
                ledger.apply(result("E2E-001", "MED-002", "50.00",
                        PixMedRefundProcessor.RefundStatus.REJECTED, "P-002"));
        PixMedRefundLedger.OriginalTransaction balance =
                ledger.findOriginal("E2E-001");

        assertEquals(money("150.00"), accepted.amount());
        assertEquals(1, accepted.version());
        assertEquals(money("150.00"), balance.committedAmount());
        assertEquals(money("50.00"), balance.rejectedAmount());
        assertEquals(money("350.00"), balance.remainingAmount());
        assertEquals(2, balance.refundCount());
    }

    @Test
    void duplicateNotificationDigestDoesNotChangeBalanceOrAudit() {
        PixMedRefundLedger ledger = new PixMedRefundLedger();
        ledger.registerOriginal("E2E-001", money("300.00"));
        PixMedRefundNotificationOrchestrator.RefundCaseResult result =
                result("E2E-001", "MED-001", "80.00",
                        PixMedRefundProcessor.RefundStatus.PROCESSING, "P-001");

        PixMedRefundLedger.RefundPosition first = ledger.apply(result);
        PixMedRefundLedger.RefundPosition duplicate = ledger.apply(result);

        assertEquals(first, duplicate);
        assertEquals(2, ledger.auditTrail().size());
        assertEquals(money("80.00"),
                ledger.findOriginal("E2E-001").committedAmount());
    }

    @Test
    void refundIdentifierCannotBeReusedForDifferentTransactionOrAmount() {
        PixMedRefundLedger ledger = new PixMedRefundLedger();
        ledger.registerOriginal("E2E-001", money("200.00"));
        ledger.registerOriginal("E2E-002", money("200.00"));
        ledger.apply(result("E2E-001", "MED-SAME", "25.00",
                PixMedRefundProcessor.RefundStatus.ACCEPTED, "P-001"));

        assertThrows(
                PixMedRefundLedger.RefundLedgerConflictException.class,
                () -> ledger.apply(result("E2E-002", "MED-SAME", "25.00",
                        PixMedRefundProcessor.RefundStatus.ACCEPTED, "P-002")));
        assertThrows(
                PixMedRefundLedger.RefundLedgerConflictException.class,
                () -> ledger.apply(result("E2E-001", "MED-SAME", "26.00",
                        PixMedRefundProcessor.RefundStatus.ACCEPTED, "P-001")));
        assertEquals(1, ledger.findOriginal("E2E-001").refundCount());
        assertEquals(0, ledger.findOriginal("E2E-002").refundCount());
    }

    @Test
    void rejectsRefundForUnknownOriginalTransaction() {
        PixMedRefundLedger ledger = new PixMedRefundLedger();

        assertThrows(
                IllegalArgumentException.class,
                () -> ledger.apply(result("E2E-MISSING", "MED-001", "5.00",
                        PixMedRefundProcessor.RefundStatus.ACCEPTED, "P-001")));
        assertTrue(ledger.auditTrail().isEmpty());
    }

    @Test
    void preventsCumulativeRefundsFromExceedingOriginalAmount() {
        PixMedRefundLedger ledger = new PixMedRefundLedger();
        ledger.registerOriginal("E2E-001", money("100.00"));
        ledger.apply(result("E2E-001", "MED-001", "70.00",
                PixMedRefundProcessor.RefundStatus.PROCESSING, "P-001"));

        assertThrows(
                PixMedRefundLedger.RefundLedgerConflictException.class,
                () -> ledger.apply(result("E2E-001", "MED-002", "30.01",
                        PixMedRefundProcessor.RefundStatus.ACCEPTED, "P-002")));
        assertEquals(1, ledger.findOriginal("E2E-001").refundCount());
        assertEquals(money("70.00"),
                ledger.findOriginal("E2E-001").committedAmount());
    }

    @Test
    void rejectedRefundReleasesReservedAmountForAnotherRequest() {
        PixMedRefundLedger ledger = new PixMedRefundLedger();
        ledger.registerOriginal("E2E-001", money("100.00"));
        ledger.apply(result("E2E-001", "MED-001", "100.00",
                PixMedRefundProcessor.RefundStatus.PROCESSING, "P-001"));

        PixMedRefundNotificationOrchestrator.RefundCaseResult rejected =
                result("E2E-001", "MED-001", "100.00",
                        PixMedRefundProcessor.RefundStatus.REJECTED, "P-001");
        ledger.apply(rejected);
        PixMedRefundLedger.RefundPosition next = ledger.apply(
                result("E2E-001", "MED-002", "100.00",
                        PixMedRefundProcessor.RefundStatus.ACCEPTED, "P-002"));

        assertEquals(PixMedRefundProcessor.RefundStatus.ACCEPTED, next.status());
        assertEquals(money("100.00"),
                ledger.findOriginal("E2E-001").committedAmount());
        assertEquals(money("100.00"),
                ledger.findOriginal("E2E-001").rejectedAmount());
    }

    @Test
    void enforcesMonotonicStatusTransitionsAndTerminalStates() {
        PixMedRefundLedger ledger = new PixMedRefundLedger();
        ledger.registerOriginal("E2E-001", money("300.00"));
        ledger.apply(result("E2E-001", "MED-001", "50.00",
                PixMedRefundProcessor.RefundStatus.ACCEPTED, "P-001"));

        PixMedRefundLedger.RefundPosition processing = ledger.apply(
                result("E2E-001", "MED-001", "50.00",
                        PixMedRefundProcessor.RefundStatus.PROCESSING, "P-001"));
        PixMedRefundLedger.RefundPosition completed = ledger.apply(
                result("E2E-001", "MED-001", "50.00",
                        PixMedRefundProcessor.RefundStatus.COMPLETED, "P-001"));

        assertEquals(2, processing.version());
        assertEquals(3, completed.version());
        assertEquals(2, processing.statusSequence());
        assertEquals(3, completed.statusSequence());
        assertEquals(3, completed.asMap().get("statusSequence"));
        assertThrows(
                PixMedRefundLedger.RefundLedgerConflictException.class,
                () -> ledger.apply(result("E2E-001", "MED-001", "50.00",
                        PixMedRefundProcessor.RefundStatus.PROCESSING, "P-001")));
        assertThrows(
                PixMedRefundLedger.RefundLedgerConflictException.class,
                () -> ledger.apply(result("E2E-001", "MED-001", "50.00",
                        PixMedRefundProcessor.RefundStatus.REJECTED, "P-001")));
        assertEquals(money("50.00"),
                ledger.findOriginal("E2E-001").committedAmount());
    }

    @Test
    void notificationDigestAndPayloadMustMatchResult() {
        PixMedRefundLedger ledger = new PixMedRefundLedger();
        ledger.registerOriginal("E2E-001", money("100.00"));
        PixMedRefundNotificationOrchestrator.RefundCaseResult result =
                result("E2E-001", "MED-001", "20.00",
                        PixMedRefundProcessor.RefundStatus.ACCEPTED, "P-001");
        PixMedRefundNotificationOrchestrator.RefundNotificationEvent event =
                result.event();
        PixMedRefundNotificationOrchestrator.RefundNotificationEvent tampered =
                new PixMedRefundNotificationOrchestrator.RefundNotificationEvent(
                        event.schemaVersion(),
                        event.eventType(),
                        event.notificationId(),
                        event.recipientId(),
                        event.channels(),
                        event.priority(),
                        "f".repeat(64),
                        event.payload());
        PixMedRefundNotificationOrchestrator.RefundCaseResult tamperedResult =
                new PixMedRefundNotificationOrchestrator.RefundCaseResult(
                        result.refundId(),
                        result.originalEndToEndId(),
                        result.amount(),
                        result.reason(),
                        result.status(),
                        result.protocol(),
                        result.recipientId(),
                        tampered,
                        result.transitions(),
                        result.notificationPublished());

        assertThrows(IllegalArgumentException.class,
                () -> ledger.apply(tamperedResult));
        assertEquals(1, ledger.auditTrail().size());
    }

    @Test
    void requiresOriginalRegistrationToBeIdempotentAcrossBatchResults() {
        PixMedRefundLedger ledger = new PixMedRefundLedger();
        ledger.registerOriginal("E2E-001", money("80.00"));
        ledger.registerOriginal("E2E-002", money("90.00"));
        List<PixMedRefundNotificationOrchestrator.RefundCaseResult> results =
                List.of(
                        result("E2E-001", "MED-001", "10.00",
                                PixMedRefundProcessor.RefundStatus.ACCEPTED, "P-001"),
                        result("E2E-002", "MED-002", "20.00",
                                PixMedRefundProcessor.RefundStatus.COMPLETED, "P-002"));

        for (PixMedRefundNotificationOrchestrator.RefundCaseResult result : results) {
            ledger.apply(result);
        }

        assertEquals(2, ledger.summarize().transactionCount());
        assertEquals(2, ledger.summarize().refundCount());
        assertEquals(money("30.00"), ledger.summarize().committedAmount());
    }

    @Test
    void exposesDeterministicSortedRefundListingAndSnapshot() {
        PixMedRefundLedger ledger = new PixMedRefundLedger();
        ledger.registerOriginal("E2E-001", money("300.00"));
        ledger.apply(result("E2E-001", "MED-Z", "25.00",
                PixMedRefundProcessor.RefundStatus.ACCEPTED, "P-Z"));
        ledger.apply(result("E2E-001", "MED-A", "35.00",
                PixMedRefundProcessor.RefundStatus.PROCESSING, "P-A"));

        List<PixMedRefundLedger.RefundPosition> listed =
                ledger.listRefunds("E2E-001");
        Map<String, Object> snapshot = ledger.exportSnapshot();

        assertEquals(List.of("MED-A", "MED-Z"),
                listed.stream().map(PixMedRefundLedger.RefundPosition::refundId).toList());
        assertEquals(1, snapshot.get("schemaVersion").equals("1.0") ? 1 : 0);
        assertEquals(2, ((Map<?, ?>) snapshot.get("summary")).get("refundCount"));
        assertEquals(2, ((List<?>) snapshot.get("refunds")).size());
    }

    @Test
    void summaryCountsStatusReasonAndAmountsInMinorUnits() {
        PixMedRefundLedger ledger = new PixMedRefundLedger();
        ledger.registerOriginal("E2E-001", money("200.00"));
        ledger.registerOriginal("E2E-002", money("100.00"));
        ledger.apply(result("E2E-001", "MED-001", "30.10",
                PixMedRefundProcessor.RefundStatus.ACCEPTED, "P-001"));
        ledger.apply(result("E2E-001", "MED-002", "10.20",
                PixMedRefundProcessor.RefundStatus.REJECTED, "P-002"));
        ledger.apply(result("E2E-002", "MED-003", "50.50",
                PixMedRefundProcessor.RefundStatus.COMPLETED, "P-003"));

        PixMedRefundLedger.ReconciliationSummary summary = ledger.summarize();

        assertEquals(2, summary.transactionCount());
        assertEquals(3, summary.refundCount());
        assertEquals(money("300.00"), summary.originalAmount());
        assertEquals(money("80.60"), summary.committedAmount());
        assertEquals(money("10.20"), summary.rejectedAmount());
        assertEquals(money("219.40"), summary.remainingAmount());
        assertEquals(1, summary.statusCounts().get("ACCEPTED") == null ? 0
                : summary.statusCounts().get("ACCEPTED"));
        assertEquals(5, summary.auditEventCount());
        assertEquals(64, summary.auditDigest().length());
    }

    @Test
    void verifiesHashChainedAuditAfterOriginalsAndRefundUpdates() {
        PixMedRefundLedger ledger = new PixMedRefundLedger();
        ledger.registerOriginal("E2E-001", money("200.00"));
        ledger.apply(result("E2E-001", "MED-001", "50.00",
                PixMedRefundProcessor.RefundStatus.ACCEPTED, "P-001"));
        ledger.apply(result("E2E-001", "MED-001", "50.00",
                PixMedRefundProcessor.RefundStatus.COMPLETED, "P-001"));

        List<PixMedRefundLedger.RefundAuditEntry> audit = ledger.auditTrail();

        assertTrue(ledger.verifyAudit());
        assertEquals(3, audit.size());
        assertEquals("0".repeat(64), audit.get(0).previousDigest());
        assertEquals(audit.get(0).digest(), audit.get(1).previousDigest());
        assertEquals(audit.get(1).digest(), audit.get(2).previousDigest());
        assertEquals(1, audit.get(0).sequence());
        assertEquals(3, audit.get(2).sequence());
    }

    @Test
    void concurrentDistinctRefundsNeverOvercommitOriginalAmount() throws Exception {
        PixMedRefundLedger ledger = new PixMedRefundLedger();
        ledger.registerOriginal("E2E-CONCURRENT", money("20.00"));
        int requests = 64;
        AtomicInteger applied = new AtomicInteger();
        ConcurrentLinkedQueue<Throwable> unexpected = new ConcurrentLinkedQueue<>();
        ExecutorService executor = Executors.newFixedThreadPool(12);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int index = 0; index < requests; index++) {
            int current = index;
            futures.add(executor.submit(() -> {
                try {
                    start.await();
                    ledger.apply(result(
                            "E2E-CONCURRENT",
                            "MED-CONCURRENT-" + current,
                            "1.00",
                            PixMedRefundProcessor.RefundStatus.ACCEPTED,
                            "P-" + current));
                    applied.incrementAndGet();
                } catch (PixMedRefundLedger.RefundLedgerConflictException expected) {
                    assertTrue(expected.getMessage().contains("ultrapassa"));
                } catch (Throwable failure) {
                    unexpected.add(failure);
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> future : futures) {
            future.get(10, TimeUnit.SECONDS);
        }
        executor.shutdown();
        assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));

        assertTrue(unexpected.isEmpty(), unexpected.toString());
        assertEquals(20, applied.get());
        assertEquals(money("20.00"),
                ledger.findOriginal("E2E-CONCURRENT").committedAmount());
        assertEquals(20, ledger.findOriginal("E2E-CONCURRENT").refundCount());
        assertTrue(ledger.verifyAudit());
    }

    @Test
    void concurrentDuplicateResultCreatesOneRefundAndOneAuditEntry() throws Exception {
        PixMedRefundLedger ledger = new PixMedRefundLedger();
        ledger.registerOriginal("E2E-DUP", money("100.00"));
        PixMedRefundNotificationOrchestrator.RefundCaseResult result =
                result("E2E-DUP", "MED-DUP", "10.00",
                        PixMedRefundProcessor.RefundStatus.PROCESSING, "P-DUP");
        ExecutorService executor = Executors.newFixedThreadPool(10);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int index = 0; index < 40; index++) {
            futures.add(executor.submit(() -> {
                start.await();
                ledger.apply(result);
                return null;
            }));
        }
        start.countDown();
        for (Future<?> future : futures) {
            future.get(10, TimeUnit.SECONDS);
        }
        executor.shutdown();

        assertEquals(1, ledger.findOriginal("E2E-DUP").refundCount());
        assertEquals(2, ledger.auditTrail().size());
        assertEquals(1, ledger.findRefund("MED-DUP").version());
        assertTrue(ledger.verifyAudit());
    }

    @Test
    void processesTenThousandRefundsWithoutLosingMinorUnits() {
        PixMedRefundLedger ledger = new PixMedRefundLedger();
        int count = 10_000;
        for (int index = 0; index < count; index++) {
            ledger.registerOriginal("E2E-VOLUME-" + index, money("0.03"));
        }
        for (int index = 0; index < count; index++) {
            ledger.apply(result(
                    "E2E-VOLUME-" + index,
                    "MED-VOLUME-" + index,
                    "0.01",
                    PixMedRefundProcessor.RefundStatus.COMPLETED,
                    "P-" + index));
        }

        PixMedRefundLedger.ReconciliationSummary summary = ledger.summarize();

        assertEquals(count, summary.transactionCount());
        assertEquals(count, summary.refundCount());
        assertEquals(money("300.00"), summary.originalAmount());
        assertEquals(money("100.00"), summary.committedAmount());
        assertEquals(money("200.00"), summary.remainingAmount());
        assertEquals(count * 2, summary.auditEventCount());
        assertTrue(ledger.verifyAudit());
    }

    @Test
    void emptyLedgerHasZeroSummaryAndValidAudit() {
        PixMedRefundLedger ledger = new PixMedRefundLedger();

        PixMedRefundLedger.ReconciliationSummary summary = ledger.summarize();

        assertEquals(0, summary.transactionCount());
        assertEquals(0, summary.refundCount());
        assertEquals(money("0.00"), summary.originalAmount());
        assertEquals(money("0.00"), summary.committedAmount());
        assertEquals(money("0.00"), summary.remainingAmount());
        assertEquals("0".repeat(64), summary.auditDigest());
        assertTrue(ledger.verifyAudit());
        assertNull(ledger.findOriginal("E2E-MISSING"));
        assertNull(ledger.findRefund("MED-MISSING"));
        assertFalse(summary.statusCounts().containsKey("ACCEPTED"));
    }

    private PixMedRefundNotificationOrchestrator.RefundCaseResult result(
            String transactionId,
            String refundId,
            String amount,
            PixMedRefundProcessor.RefundStatus status,
            String protocol) {
        PixMedRefundNotificationOrchestrator orchestrator =
                new PixMedRefundNotificationOrchestrator(
                        new PixMedRefundProcessor(),
                        CLOCK);
        return orchestrator.process(
                new PixMedRefundProcessor.RefundRequest(
                        transactionId,
                        refundId,
                        money("1000.00"),
                        money("0.00"),
                        money(amount),
                        PixMedRefundProcessor.RefundReason.OPERATIONAL_FAILURE,
                        Instant.parse("2026-12-07T10:00:00Z")),
                command -> new PixMedRefundProcessor.RefundReceipt(
                        command.refundId(),
                        command.amount(),
                        status,
                        protocol),
                "customer-test");
    }

    private BigDecimal money(String amount) {
        return new BigDecimal(amount);
    }
}

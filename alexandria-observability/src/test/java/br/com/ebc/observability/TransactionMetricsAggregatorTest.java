// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.observability;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TransactionMetricsAggregatorTest {

    private static final Instant WINDOW_END = Instant.parse("2026-12-07T10:01:00Z");

    @Test
    void aggregatesThroughputLatencyAndSpiErrorsWithinRollingWindow() {
        TransactionMetricsAggregator aggregator =
                new TransactionMetricsAggregator(Duration.ofMinutes(1));
        aggregator.recordTransactionCompleted(WINDOW_END.minusSeconds(60));
        aggregator.recordTransactionCompleted(WINDOW_END);
        aggregator.recordLedgerLatency(new BigDecimal("25.250"), WINDOW_END.minusSeconds(5));
        aggregator.recordLedgerLatency(new BigDecimal("50.750"), WINDOW_END);
        aggregator.recordSpiResponse(true, WINDOW_END.minusSeconds(3));
        aggregator.recordSpiResponse(false, WINDOW_END.minusSeconds(2));
        aggregator.recordSpiResponse(true, WINDOW_END);

        TransactionMetricsSnapshot snapshot = aggregator.snapshot(WINDOW_END);

        assertAll(
                () -> assertEquals(2, snapshot.transactionCount()),
                () -> assertEquals(new BigDecimal("0.033"), snapshot.transactionsPerSecond()),
                () -> assertEquals(2, snapshot.ledgerLatencySampleCount()),
                () -> assertEquals(
                        new BigDecimal("38.000"), snapshot.averageLedgerLatencyMillis()),
                () -> assertEquals(3, snapshot.spiResponseCount()),
                () -> assertEquals(1, snapshot.spiFailureCount()),
                () -> assertEquals(
                        new BigDecimal("33.33"), snapshot.spiErrorRatePercentage()),
                () -> assertEquals(WINDOW_END.minusSeconds(60), snapshot.windowStart()),
                () -> assertEquals(WINDOW_END, snapshot.windowEnd()));
    }

    @Test
    void excludesSamplesBeforeTheWindowAndSamplesAfterSnapshotInstant() {
        TransactionMetricsAggregator aggregator =
                new TransactionMetricsAggregator(Duration.ofMinutes(1));
        aggregator.recordTransactionCompleted(WINDOW_END.minusSeconds(61));
        aggregator.recordTransactionCompleted(WINDOW_END.minusSeconds(30));
        aggregator.recordTransactionCompleted(WINDOW_END.plusSeconds(1));

        TransactionMetricsSnapshot snapshot = aggregator.snapshot(WINDOW_END);

        assertEquals(1, snapshot.transactionCount());
        assertEquals(new BigDecimal("0.017"), snapshot.transactionsPerSecond());
    }

    @Test
    void returnsScaleStableZeroesWhenNoSamplesExist() {
        TransactionMetricsSnapshot snapshot = new TransactionMetricsAggregator(
                Duration.ofSeconds(30)).snapshot(WINDOW_END);

        assertAll(
                () -> assertEquals(0, snapshot.transactionCount()),
                () -> assertEquals(new BigDecimal("0.000"), snapshot.transactionsPerSecond()),
                () -> assertEquals(
                        new BigDecimal("0.000"), snapshot.averageLedgerLatencyMillis()),
                () -> assertEquals(0, snapshot.spiResponseCount()),
                () -> assertEquals(new BigDecimal("0.00"), snapshot.spiErrorRatePercentage()));
    }

    @Test
    void rejectsNegativeLatencyAndValuesWithMoreThanThreeDecimals() {
        TransactionMetricsAggregator aggregator =
                new TransactionMetricsAggregator(Duration.ofMinutes(1));

        assertThrows(IllegalArgumentException.class,
                () -> aggregator.recordLedgerLatency(new BigDecimal("-0.001"), WINDOW_END));
        assertThrows(IllegalArgumentException.class,
                () -> aggregator.recordLedgerLatency(new BigDecimal("1.0001"), WINDOW_END));
        assertThrows(IllegalArgumentException.class,
                () -> aggregator.recordLedgerLatency(null, WINDOW_END));
    }

    @Test
    void rejectsMissingMetricTimestampsAndInvalidWindows() {
        assertThrows(IllegalArgumentException.class,
                () -> new TransactionMetricsAggregator(Duration.ZERO));
        assertThrows(IllegalArgumentException.class,
                () -> new TransactionMetricsAggregator(Duration.ofNanos(100)));
        assertThrows(IllegalArgumentException.class,
                () -> new TransactionMetricsAggregator(null));
        TransactionMetricsAggregator aggregator =
                new TransactionMetricsAggregator(Duration.ofSeconds(1));

        assertThrows(NullPointerException.class,
                () -> aggregator.recordTransactionCompleted(null));
        assertThrows(NullPointerException.class,
                () -> aggregator.recordSpiResponse(true, null));
        assertThrows(NullPointerException.class, () -> aggregator.snapshot(null));
    }

    @Test
    void calculatesFiftyThousandEventsWithoutLosingCounts() {
        TransactionMetricsAggregator aggregator =
                new TransactionMetricsAggregator(Duration.ofSeconds(60));
        for (int sample = 0; sample < 50_000; sample++) {
            aggregator.recordTransactionCompleted(WINDOW_END);
        }

        TransactionMetricsSnapshot snapshot = aggregator.snapshot(WINDOW_END);

        assertEquals(50_000, snapshot.transactionCount());
        assertEquals(new BigDecimal("833.333"), snapshot.transactionsPerSecond());
    }

    @Test
    void aggregatesPixMedVarianceOncePerReconciliationWithinTheRollingWindow() {
        TransactionMetricsAggregator aggregator =
                new TransactionMetricsAggregator(Duration.ofMinutes(1));
        UUID reconciliationId = UUID.fromString(
                "88396266-ec83-41e2-9952-27410e0f3006");
        aggregator.recordPixMedRefundReconciliation(
                reconciliationId,
                new BigDecimal("0.02"),
                new BigDecimal("0.01"),
                WINDOW_END);
        aggregator.recordPixMedRefundReconciliation(
                reconciliationId,
                new BigDecimal("0.02"),
                new BigDecimal("0.01"),
                WINDOW_END);

        TransactionMetricsSnapshot snapshot = aggregator.snapshot(WINDOW_END);

        assertAll(
                () -> assertEquals(1, snapshot.pixMedRefundReconciliationCount()),
                () -> assertEquals(1, snapshot.pixMedRefundDivergenceCount()),
                () -> assertEquals(
                        new BigDecimal("0.01"),
                        snapshot.pixMedRefundAbsoluteVariance()));
        assertThrows(IllegalArgumentException.class,
                () -> aggregator.recordPixMedRefundReconciliation(
                        reconciliationId,
                        new BigDecimal("0.03"),
                        new BigDecimal("0.01"),
                        WINDOW_END));
    }

    @Test
    void aggregatesSessionEventDeliveryOutcomesWithinTheRollingWindow() {
        TransactionMetricsAggregator aggregator =
                new TransactionMetricsAggregator(Duration.ofMinutes(1));
        aggregator.recordSessionEventOutcome(
                TransactionMetricsAggregator.SessionEventOutcome.APPLIED,
                WINDOW_END.minusSeconds(60));
        aggregator.recordSessionEventOutcome(
                TransactionMetricsAggregator.SessionEventOutcome.DUPLICATE,
                WINDOW_END);
        aggregator.recordSessionEventOutcome(
                TransactionMetricsAggregator.SessionEventOutcome.STALE,
                WINDOW_END.minusSeconds(61));
        aggregator.recordSessionEventOutcome(
                TransactionMetricsAggregator.SessionEventOutcome.CONFLICT,
                WINDOW_END.minusSeconds(1));
        aggregator.recordSessionBatchCommitFailure(WINDOW_END);

        TransactionMetricsSnapshot snapshot = aggregator.snapshot(WINDOW_END);

        assertAll(
                () -> assertEquals(1, snapshot.sessionEventAppliedCount()),
                () -> assertEquals(1, snapshot.sessionEventDuplicateCount()),
                () -> assertEquals(0, snapshot.sessionEventStaleCount()),
                () -> assertEquals(1, snapshot.sessionEventConflictCount()),
                () -> assertEquals(1, snapshot.sessionBatchCommitFailureCount()));
    }

    @Test
    void dropsExpiredConflictAndCommitFailureSamplesAtTheWindowBoundary() {
        TransactionMetricsAggregator aggregator =
                new TransactionMetricsAggregator(Duration.ofMinutes(1));
        aggregator.recordSessionEventOutcome(
                TransactionMetricsAggregator.SessionEventOutcome.CONFLICT,
                WINDOW_END.minusSeconds(61));
        aggregator.recordSessionBatchCommitFailure(WINDOW_END.minusSeconds(61));
        aggregator.recordSessionEventOutcome(
                TransactionMetricsAggregator.SessionEventOutcome.CONFLICT,
                WINDOW_END.minusSeconds(60));

        TransactionMetricsSnapshot snapshot = aggregator.snapshot(WINDOW_END);

        assertAll(
                () -> assertEquals(WINDOW_END.minusSeconds(60), snapshot.windowStart()),
                () -> assertEquals(1, snapshot.sessionEventConflictCount()),
                () -> assertEquals(0, snapshot.sessionBatchCommitFailureCount()));
    }
}

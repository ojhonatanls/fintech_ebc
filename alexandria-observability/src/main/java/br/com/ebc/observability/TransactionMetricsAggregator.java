// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.observability;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.TreeMap;
import java.util.HashMap;
import java.util.UUID;

public class TransactionMetricsAggregator {

    public enum SessionEventOutcome {
        APPLIED,
        DUPLICATE,
        STALE,
        CONFLICT
    }

    private static final int RATE_SCALE = 3;
    private static final int LATENCY_SCALE = 3;
    private static final int ERROR_RATE_SCALE = 2;
    private static final BigDecimal THOUSAND = new BigDecimal("1000");
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final Duration window;
    private final long windowMillis;
    private final NavigableMap<Instant, MetricBucket> buckets = new TreeMap<>();
    private final Map<UUID, PixMedSample> pixMedSamples = new HashMap<>();

    public TransactionMetricsAggregator(Duration window) {
        if (window == null || window.isNegative() || window.isZero()
                || window.toMillis() <= 0) {
            throw new IllegalArgumentException("Metric window must be at least one millisecond");
        }
        this.window = window;
        this.windowMillis = window.toMillis();
    }

    public Duration window() {
        return window;
    }

    public synchronized void recordTransactionCompleted(Instant occurredAt) {
        bucket(occurredAt).transactionCount++;
    }

    public synchronized void recordLedgerLatency(
            BigDecimal latencyMillis,
            Instant occurredAt) {
        BigDecimal latency = validateLatency(latencyMillis);
        MetricBucket bucket = bucket(occurredAt);
        bucket.ledgerLatencyTotal = bucket.ledgerLatencyTotal.add(latency);
        bucket.ledgerLatencySampleCount++;
    }

    public synchronized void recordSpiResponse(boolean successful, Instant occurredAt) {
        MetricBucket bucket = bucket(occurredAt);
        bucket.spiResponseCount++;
        if (!successful) {
            bucket.spiFailureCount++;
        }
    }

    public synchronized void recordSessionEventOutcome(
            SessionEventOutcome outcome,
            Instant occurredAt) {
        Objects.requireNonNull(outcome, "Session event outcome is required");
        MetricBucket bucket = bucket(occurredAt);
        switch (outcome) {
            case APPLIED -> bucket.sessionEventAppliedCount++;
            case DUPLICATE -> bucket.sessionEventDuplicateCount++;
            case STALE -> bucket.sessionEventStaleCount++;
            case CONFLICT -> bucket.sessionEventConflictCount++;
        }
    }

    public synchronized void recordSessionBatchCommitFailure(Instant occurredAt) {
        bucket(occurredAt).sessionBatchCommitFailureCount++;
    }

    public synchronized void recordPixMedRefundReconciliation(
            UUID reconciliationId,
            BigDecimal expectedVolume,
            BigDecimal observedVolume,
            Instant occurredAt) {
        Objects.requireNonNull(reconciliationId, "PIX MED reconciliation id is required");
        BigDecimal expected = validateRefundVolume(expectedVolume);
        BigDecimal observed = validateRefundVolume(observedVolume);
        Objects.requireNonNull(occurredAt, "PIX MED reconciliation timestamp is required");
        PixMedSample prior = pixMedSamples.get(reconciliationId);
        if (prior != null) {
            if (!prior.matches(occurredAt, expected, observed)) {
                throw new IllegalArgumentException(
                        "PIX MED reconciliation id was replayed with different totals");
            }
            return;
        }
        BigDecimal absoluteVariance = expected.subtract(observed).abs();
        MetricBucket bucket = bucket(occurredAt);
        bucket.pixMedRefundReconciliationCount++;
        if (absoluteVariance.signum() != 0) {
            bucket.pixMedRefundDivergenceCount++;
        }
        bucket.pixMedRefundAbsoluteVariance =
                bucket.pixMedRefundAbsoluteVariance.add(absoluteVariance);
        pixMedSamples.put(
                reconciliationId,
                new PixMedSample(occurredAt, expected, observed));
    }

    public synchronized TransactionMetricsSnapshot snapshot(Instant asOf) {
        Objects.requireNonNull(asOf, "Snapshot instant is required");
        Instant windowStart = asOf.minus(window);
        buckets.headMap(windowStart, false).clear();
        pixMedSamples.entrySet().removeIf(
                sample -> sample.getValue().occurredAt().isBefore(windowStart));

        long transactionCount = 0;
        long ledgerLatencySampleCount = 0;
        long spiResponseCount = 0;
        long spiFailureCount = 0;
        long sessionEventAppliedCount = 0;
        long sessionEventDuplicateCount = 0;
        long sessionEventStaleCount = 0;
        long sessionEventConflictCount = 0;
        long sessionBatchCommitFailureCount = 0;
        long pixMedRefundReconciliationCount = 0;
        long pixMedRefundDivergenceCount = 0;
        BigDecimal ledgerLatencyTotal = BigDecimal.ZERO;
        BigDecimal pixMedRefundAbsoluteVariance = BigDecimal.ZERO;
        for (Map.Entry<Instant, MetricBucket> entry
                : buckets.subMap(windowStart, true, asOf, true).entrySet()) {
            MetricBucket bucket = entry.getValue();
            transactionCount += bucket.transactionCount;
            ledgerLatencySampleCount += bucket.ledgerLatencySampleCount;
            ledgerLatencyTotal = ledgerLatencyTotal.add(bucket.ledgerLatencyTotal);
            spiResponseCount += bucket.spiResponseCount;
            spiFailureCount += bucket.spiFailureCount;
            sessionEventAppliedCount += bucket.sessionEventAppliedCount;
            sessionEventDuplicateCount += bucket.sessionEventDuplicateCount;
            sessionEventStaleCount += bucket.sessionEventStaleCount;
            sessionEventConflictCount += bucket.sessionEventConflictCount;
            sessionBatchCommitFailureCount += bucket.sessionBatchCommitFailureCount;
            pixMedRefundReconciliationCount += bucket.pixMedRefundReconciliationCount;
            pixMedRefundDivergenceCount += bucket.pixMedRefundDivergenceCount;
            pixMedRefundAbsoluteVariance = pixMedRefundAbsoluteVariance.add(
                    bucket.pixMedRefundAbsoluteVariance);
        }

        BigDecimal transactionsPerSecond = BigDecimal.valueOf(transactionCount)
                .multiply(THOUSAND)
                .divide(BigDecimal.valueOf(windowMillis), RATE_SCALE, RoundingMode.HALF_UP);
        BigDecimal averageLatency = ledgerLatencySampleCount == 0
                ? BigDecimal.ZERO.setScale(LATENCY_SCALE)
                : ledgerLatencyTotal.divide(
                        BigDecimal.valueOf(ledgerLatencySampleCount),
                        LATENCY_SCALE,
                        RoundingMode.HALF_UP);
        BigDecimal errorRate = spiResponseCount == 0
                ? BigDecimal.ZERO.setScale(ERROR_RATE_SCALE)
                : BigDecimal.valueOf(spiFailureCount)
                        .multiply(HUNDRED)
                        .divide(BigDecimal.valueOf(spiResponseCount),
                                ERROR_RATE_SCALE,
                                RoundingMode.HALF_UP);

        return new TransactionMetricsSnapshot(
                transactionCount,
                transactionsPerSecond,
                ledgerLatencySampleCount,
                averageLatency,
                spiResponseCount,
                spiFailureCount,
                errorRate,
                windowStart,
                asOf,
                sessionEventAppliedCount,
                sessionEventDuplicateCount,
                sessionEventStaleCount,
                sessionEventConflictCount,
                sessionBatchCommitFailureCount,
                pixMedRefundReconciliationCount,
                pixMedRefundDivergenceCount,
                pixMedRefundAbsoluteVariance.setScale(2, RoundingMode.HALF_UP));
    }

    private MetricBucket bucket(Instant occurredAt) {
        Objects.requireNonNull(occurredAt, "Metric timestamp is required");
        return buckets.computeIfAbsent(occurredAt, ignored -> new MetricBucket());
    }

    private BigDecimal validateLatency(BigDecimal latencyMillis) {
        if (latencyMillis == null || latencyMillis.signum() < 0
                || latencyMillis.stripTrailingZeros().scale() > LATENCY_SCALE) {
            throw new IllegalArgumentException(
                    "Ledger latency must be nonnegative and have at most three decimals");
        }
        return latencyMillis.setScale(LATENCY_SCALE, RoundingMode.UNNECESSARY);
    }

    private BigDecimal validateRefundVolume(BigDecimal value) {
        if (value == null || value.signum() < 0
                || value.stripTrailingZeros().scale() > 2
                || value.precision() > 18) {
            throw new IllegalArgumentException(
                    "PIX MED refund volume must be a nonnegative ledger amount");
        }
        return value.setScale(2, RoundingMode.UNNECESSARY);
    }

    private static final class MetricBucket {
        private long transactionCount;
        private BigDecimal ledgerLatencyTotal = BigDecimal.ZERO;
        private long ledgerLatencySampleCount;
        private long spiResponseCount;
        private long spiFailureCount;
        private long sessionEventAppliedCount;
        private long sessionEventDuplicateCount;
        private long sessionEventStaleCount;
        private long sessionEventConflictCount;
        private long sessionBatchCommitFailureCount;
        private long pixMedRefundReconciliationCount;
        private long pixMedRefundDivergenceCount;
        private BigDecimal pixMedRefundAbsoluteVariance = BigDecimal.ZERO;
    }

    private record PixMedSample(
            Instant occurredAt,
            BigDecimal expectedVolume,
            BigDecimal observedVolume) {
        private boolean matches(
                Instant instant,
                BigDecimal expected,
                BigDecimal observed) {
            return occurredAt.equals(instant)
                    && expectedVolume.compareTo(expected) == 0
                    && observedVolume.compareTo(observed) == 0;
        }
    }
}

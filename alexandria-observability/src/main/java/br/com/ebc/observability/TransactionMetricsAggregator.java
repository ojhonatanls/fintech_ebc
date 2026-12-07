package br.com.ebc.observability;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.TreeMap;

public class TransactionMetricsAggregator {

    private static final int RATE_SCALE = 3;
    private static final int LATENCY_SCALE = 3;
    private static final int ERROR_RATE_SCALE = 2;
    private static final BigDecimal THOUSAND = new BigDecimal("1000");
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private final Duration window;
    private final long windowMillis;
    private final NavigableMap<Instant, MetricBucket> buckets = new TreeMap<>();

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

    public synchronized TransactionMetricsSnapshot snapshot(Instant asOf) {
        Objects.requireNonNull(asOf, "Snapshot instant is required");
        Instant windowStart = asOf.minus(window);
        buckets.headMap(windowStart, false).clear();

        long transactionCount = 0;
        long ledgerLatencySampleCount = 0;
        long spiResponseCount = 0;
        long spiFailureCount = 0;
        BigDecimal ledgerLatencyTotal = BigDecimal.ZERO;
        for (Map.Entry<Instant, MetricBucket> entry
                : buckets.subMap(windowStart, true, asOf, true).entrySet()) {
            MetricBucket bucket = entry.getValue();
            transactionCount += bucket.transactionCount;
            ledgerLatencySampleCount += bucket.ledgerLatencySampleCount;
            ledgerLatencyTotal = ledgerLatencyTotal.add(bucket.ledgerLatencyTotal);
            spiResponseCount += bucket.spiResponseCount;
            spiFailureCount += bucket.spiFailureCount;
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
                asOf);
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

    private static final class MetricBucket {
        private long transactionCount;
        private BigDecimal ledgerLatencyTotal = BigDecimal.ZERO;
        private long ledgerLatencySampleCount;
        private long spiResponseCount;
        private long spiFailureCount;
    }
}

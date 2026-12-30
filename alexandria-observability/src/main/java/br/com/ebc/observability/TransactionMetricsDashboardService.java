// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.observability;

import br.com.ebc.ui.sdui.ScreenRenderer;
import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public class TransactionMetricsDashboardService {

    private final TransactionMetricsAggregator aggregator;
    private final ScreenRenderer screenRenderer;

    public TransactionMetricsDashboardService(
            TransactionMetricsAggregator aggregator,
            ScreenRenderer screenRenderer) {
        this.aggregator = Objects.requireNonNull(aggregator, "Metrics aggregator is required");
        this.screenRenderer = Objects.requireNonNull(screenRenderer, "Screen renderer is required");
    }

    public String render(JsonNode dashboard, Instant asOf) {
        if (dashboard == null || !dashboard.isObject()) {
            throw new IllegalArgumentException("Dashboard configuration is invalid");
        }
        JsonNode windowSeconds = dashboard.get("windowSeconds");
        Duration configuredWindow = windowSeconds != null && windowSeconds.isIntegralNumber()
                ? Duration.ofSeconds(windowSeconds.longValue())
                : Duration.ZERO;
        if (configuredWindow.isZero() || configuredWindow.isNegative()
                || !aggregator.window().equals(configuredWindow)) {
            throw new IllegalArgumentException("Dashboard and metric windows must match");
        }
        TransactionMetricsSnapshot snapshot = aggregator.snapshot(asOf);
        Map<String, BigDecimal> values = Map.ofEntries(
                Map.entry("transactionTps", snapshot.transactionsPerSecond()),
                Map.entry("ledgerLatencyMillis", snapshot.averageLedgerLatencyMillis()),
                Map.entry("spiErrorRatePercentage", snapshot.spiErrorRatePercentage()),
                Map.entry(
                        "pixMedRefundReconciliationCount",
                        BigDecimal.valueOf(snapshot.pixMedRefundReconciliationCount())),
                Map.entry(
                        "pixMedRefundDivergenceCount",
                        BigDecimal.valueOf(snapshot.pixMedRefundDivergenceCount())),
                Map.entry("pixMedRefundAbsoluteVariance",
                        snapshot.pixMedRefundAbsoluteVariance()),
                Map.entry(
                        "sessionEventAppliedCount",
                        BigDecimal.valueOf(snapshot.sessionEventAppliedCount())),
                Map.entry(
                        "sessionEventDuplicateCount",
                        BigDecimal.valueOf(snapshot.sessionEventDuplicateCount())),
                Map.entry(
                        "sessionEventStaleCount",
                        BigDecimal.valueOf(snapshot.sessionEventStaleCount())),
                Map.entry(
                        "sessionEventConflictCount",
                        BigDecimal.valueOf(snapshot.sessionEventConflictCount())),
                Map.entry(
                        "sessionBatchCommitFailureCount",
                        BigDecimal.valueOf(snapshot.sessionBatchCommitFailureCount())));
        return screenRenderer.renderDashboardScreen(dashboard, values);
    }
}

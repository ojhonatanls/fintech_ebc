// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.observability;

import java.math.BigDecimal;
import java.time.Instant;

public record TransactionMetricsSnapshot(
        long transactionCount,
        BigDecimal transactionsPerSecond,
        long ledgerLatencySampleCount,
        BigDecimal averageLedgerLatencyMillis,
        long spiResponseCount,
        long spiFailureCount,
        BigDecimal spiErrorRatePercentage,
        Instant windowStart,
        Instant windowEnd,
        long sessionEventAppliedCount,
        long sessionEventDuplicateCount,
        long sessionEventStaleCount,
        long sessionEventConflictCount,
        long sessionBatchCommitFailureCount,
        long pixMedRefundReconciliationCount,
        long pixMedRefundDivergenceCount,
        BigDecimal pixMedRefundAbsoluteVariance) {
}

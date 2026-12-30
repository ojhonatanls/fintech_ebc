// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record SettlementReconciliationResponse(
        UUID reconciliationId,
        String batchId,
        LocalDate referenceDate,
        UUID submissionId,
        String inputDigest,
        String sourceDigest,
        int expectedCount,
        int observedCount,
        int matchedCount,
        BigDecimal expectedVolume,
        BigDecimal observedVolume,
        BigDecimal matchedVolume,
        BigDecimal netVariance,
        String status,
        boolean reconciled,
        List<SettlementReconciliationLineResult> lines) {

    public SettlementReconciliationResponse {
        lines = List.copyOf(lines);
    }
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import java.math.BigDecimal;

public record SettlementReconciliationLineResult(
        Long transactionId,
        String outcome,
        String expectedRail,
        String observedRail,
        BigDecimal expectedAmount,
        BigDecimal observedAmount,
        int observedCount,
        BigDecimal variance,
        String riskAssessmentDigest) {

    public SettlementReconciliationLineResult(
            Long transactionId,
            String outcome,
            String expectedRail,
            String observedRail,
            BigDecimal expectedAmount,
            BigDecimal observedAmount,
            int observedCount,
            BigDecimal variance) {
        this(
                transactionId,
                outcome,
                expectedRail,
                observedRail,
                expectedAmount,
                observedAmount,
                observedCount,
                variance,
                null);
    }
}

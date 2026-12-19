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
        BigDecimal variance) {
}

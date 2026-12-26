package br.com.ebc.core.ledger;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

public record PixMedRefundReconciliationRequest(
        UUID submissionId,
        LocalDate referenceDate,
        Integer expectedCount,
        int observedCount,
        BigDecimal expectedVolume,
        BigDecimal observedVolume,
        String sourceDigest,
        String inputDigest) {

    public record Response(
            UUID reconciliationId,
            UUID submissionId,
            LocalDate referenceDate,
            Integer expectedCount,
            int observedCount,
            BigDecimal expectedVolume,
            BigDecimal observedVolume,
            BigDecimal netVariance,
            String sourceDigest,
            String inputDigest,
            String status,
            boolean reconciled) {
    }
}

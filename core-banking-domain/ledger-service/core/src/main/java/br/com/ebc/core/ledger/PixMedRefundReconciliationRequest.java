// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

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
        String inputDigest,
        String evidenceObjectKey,
        String evidenceObjectSha256) {

    public PixMedRefundReconciliationRequest(
            UUID submissionId,
            LocalDate referenceDate,
            Integer expectedCount,
            int observedCount,
            BigDecimal expectedVolume,
            BigDecimal observedVolume,
            String sourceDigest,
            String inputDigest) {
        this(
                submissionId,
                referenceDate,
                expectedCount,
                observedCount,
                expectedVolume,
                observedVolume,
                sourceDigest,
                inputDigest,
                null,
                null);
    }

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
            boolean reconciled,
            String evidenceObjectKey,
            String evidenceObjectSha256) {

        public Response(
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
            this(
                    reconciliationId,
                    submissionId,
                    referenceDate,
                    expectedCount,
                    observedCount,
                    expectedVolume,
                    observedVolume,
                    netVariance,
                    sourceDigest,
                    inputDigest,
                    status,
                    reconciled,
                    null,
                    null);
        }
    }
}

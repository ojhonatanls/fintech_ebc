// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface LedgerSettlementReconciliationRepository
        extends JpaRepository<LedgerSettlementReconciliation, UUID> {

    Optional<LedgerSettlementReconciliation> findByBatchIdAndSubmissionId(
            Long batchId, UUID submissionId);

    Optional<LedgerSettlementReconciliation> findByReconciliationIdAndBatchId(
            UUID reconciliationId, Long batchId);
}

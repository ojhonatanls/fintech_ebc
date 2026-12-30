// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LedgerSettlementBatchItemRepository
        extends JpaRepository<LedgerSettlementBatchItem, Long> {
    List<LedgerSettlementBatchItem> findByBatchIdOrderByTransacaoIdAsc(Long batchId);
    Optional<LedgerSettlementBatchItem> findByBatchIdAndTransacaoId(
            Long batchId, Long transacaoId);
}

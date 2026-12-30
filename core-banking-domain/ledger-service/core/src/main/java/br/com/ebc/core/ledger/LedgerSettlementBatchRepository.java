// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

public interface LedgerSettlementBatchRepository
        extends JpaRepository<LedgerSettlementBatch, Long> {

    Optional<LedgerSettlementBatch> findByReferenceDate(LocalDate referenceDate);

    Optional<LedgerSettlementBatch> findByBatchId(String batchId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT batch FROM LedgerSettlementBatch batch WHERE batch.batchId = :batchId")
    Optional<LedgerSettlementBatch> findByBatchIdForUpdate(
            @Param("batchId") String batchId);

    @Modifying
    @Query("UPDATE LedgerSettlementBatch batch SET batch.status = :status "
            + "WHERE batch.outboxEventId = :outboxEventId")
    int updateStatusByOutboxEventId(
            @Param("outboxEventId") UUID outboxEventId,
            @Param("status") String status);
}

package br.com.ebc.core.ledger;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

public interface LedgerSettlementBatchRepository
        extends JpaRepository<LedgerSettlementBatch, Long> {

    Optional<LedgerSettlementBatch> findByReferenceDate(LocalDate referenceDate);

    @Modifying
    @Query("UPDATE LedgerSettlementBatch batch SET batch.status = :status "
            + "WHERE batch.outboxEventId = :outboxEventId")
    int updateStatusByOutboxEventId(
            @Param("outboxEventId") UUID outboxEventId,
            @Param("status") String status);
}

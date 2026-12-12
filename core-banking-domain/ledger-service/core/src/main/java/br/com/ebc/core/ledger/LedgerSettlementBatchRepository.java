package br.com.ebc.core.ledger;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.Optional;

public interface LedgerSettlementBatchRepository
        extends JpaRepository<LedgerSettlementBatch, Long> {

    Optional<LedgerSettlementBatch> findByReferenceDate(LocalDate referenceDate);
}

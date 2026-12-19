package br.com.ebc.core.ledger;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface LedgerSettlementReconciliationLineRepository
        extends JpaRepository<LedgerSettlementReconciliationLine, Long> {

    List<LedgerSettlementReconciliationLine> findByReconciliationIdOrderByTransacaoIdAsc(
            UUID reconciliationId);
}

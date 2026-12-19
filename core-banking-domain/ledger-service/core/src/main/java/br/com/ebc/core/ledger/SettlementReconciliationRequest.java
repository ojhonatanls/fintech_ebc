package br.com.ebc.core.ledger;

import java.util.List;
import java.util.UUID;

public record SettlementReconciliationRequest(
        UUID submissionId,
        List<SettlementBankEntry> entries) {
}

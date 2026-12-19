package br.com.ebc.core.ledger;

import java.math.BigDecimal;

public record SettlementBankEntry(
        Long transactionId,
        String rail,
        BigDecimal amount) {
}

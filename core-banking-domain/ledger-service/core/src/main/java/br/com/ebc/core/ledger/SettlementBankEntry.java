// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import java.math.BigDecimal;

public record SettlementBankEntry(
        Long transactionId,
        String rail,
        BigDecimal amount) {
}

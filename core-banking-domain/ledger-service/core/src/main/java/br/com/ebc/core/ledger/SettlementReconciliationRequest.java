// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import java.util.List;
import java.util.UUID;

public record SettlementReconciliationRequest(
        UUID submissionId,
        List<SettlementBankEntry> entries) {
}

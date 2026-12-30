// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.credit.auth;

import java.math.BigDecimal;

public record AuthorizationDecision(boolean autorizada, BigDecimal scoreRisco, String motivo) {
}

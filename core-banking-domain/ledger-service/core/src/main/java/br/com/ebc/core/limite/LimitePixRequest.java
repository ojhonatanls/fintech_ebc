// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.limite;

import java.math.BigDecimal;

public record LimitePixRequest(
        BigDecimal limiteDiario,
        BigDecimal limiteNoturno) {
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.transferencia;

import java.math.BigDecimal;

public record TransferenciaRequest(
        String contaOrigem,
        String contaDestino,
        BigDecimal valor,
        String descricao
) {
}

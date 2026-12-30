// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.cartao;

import java.math.BigDecimal;
import java.util.UUID;

public record CartaoPreAutorizacaoRequest(
        BigDecimal valor,
        String chaveRede,
        String descricao,
        UUID chaveIdempotencia,
        int validadeMinutos) {
}

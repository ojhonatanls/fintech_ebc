// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.cartao;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

public record CartaoContestacaoResponse(
        UUID contestacaoId,
        Long transacaoOriginalId,
        Long cartaoId,
        BigDecimal valor,
        String status,
        String resolucao,
        LocalDateTime abertaEm,
        LocalDateTime decididaEm) {
}

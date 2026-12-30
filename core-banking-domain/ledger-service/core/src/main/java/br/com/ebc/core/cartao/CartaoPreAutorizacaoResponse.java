// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.cartao;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

public record CartaoPreAutorizacaoResponse(
        UUID retencaoId,
        Long cartaoId,
        String chaveRede,
        BigDecimal valorAutorizado,
        BigDecimal valorCapturado,
        BigDecimal valorRestante,
        String status,
        LocalDateTime expiraEm,
        Integer versao) {
}

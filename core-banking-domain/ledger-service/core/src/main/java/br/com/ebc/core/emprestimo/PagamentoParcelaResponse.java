// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.emprestimo;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record PagamentoParcelaResponse(
        Long parcelaId,
        Long transacaoId,
        BigDecimal valorPago,
        String status,
        LocalDateTime processadoEm,
        boolean jaProcessado) {
}

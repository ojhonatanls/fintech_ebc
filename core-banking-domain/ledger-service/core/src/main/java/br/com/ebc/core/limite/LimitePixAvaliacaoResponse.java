// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.limite;

import br.com.ebc.pix.engine.PixLimitCalculatorService;

import java.math.BigDecimal;

public record LimitePixAvaliacaoResponse(
        boolean aprovada,
        PixLimitCalculatorService.LimitReason motivo,
        BigDecimal restanteDiario,
        BigDecimal restanteNoturno,
        boolean periodoNoturno) {
}

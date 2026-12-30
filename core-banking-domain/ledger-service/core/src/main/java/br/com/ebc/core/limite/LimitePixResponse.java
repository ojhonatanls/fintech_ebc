// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.limite;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public record LimitePixResponse(
        Long contaId,
        BigDecimal limiteDiario,
        BigDecimal limiteNoturno,
        BigDecimal limiteDiarioPendente,
        LocalDateTime limiteDiarioEfetivoEm,
        BigDecimal limiteNoturnoPendente,
        LocalDateTime limiteNoturnoEfetivoEm,
        BigDecimal utilizadoDiario,
        BigDecimal restanteDiario,
        BigDecimal utilizadoNoturno,
        BigDecimal restanteNoturno,
        LocalDate dataJanelaNoturna,
        boolean periodoNoturno) {
}

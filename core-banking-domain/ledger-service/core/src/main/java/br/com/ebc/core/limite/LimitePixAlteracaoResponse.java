// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.limite;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record LimitePixAlteracaoResponse(
        Long id,
        String tipo,
        BigDecimal valorAnterior,
        BigDecimal valorSolicitado,
        String status,
        LocalDateTime solicitadoEm,
        LocalDateTime efetivoEm,
        LocalDateTime finalizadaEm) {
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.cartao;

import java.time.LocalDate;

public record FaturaFechamentoRequest(
        LocalDate periodoInicio,
        LocalDate periodoFim,
        LocalDate dataVencimento) {
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.openfinance;

import java.util.List;

public record ConsentimentoOpenFinanceRequest(
        Long clienteId,
        String instituicaoDestino,
        List<String> escopos) {
}

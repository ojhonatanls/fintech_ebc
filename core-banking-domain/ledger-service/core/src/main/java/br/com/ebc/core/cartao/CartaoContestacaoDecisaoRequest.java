// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.cartao;

public record CartaoContestacaoDecisaoRequest(
        boolean aceita,
        String resolucao) {
}

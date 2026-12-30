// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.pix;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record PixDevolucaoHistorico(
        String originalEndToEndId,
        Long transacaoOriginalId,
        BigDecimal valorOriginal,
        BigDecimal valorDevolvido,
        BigDecimal saldoDevolvivel,
        boolean excedeValorOriginal,
        long totalSolicitacoes,
        int pagina,
        int tamanhoPagina,
        List<Devolucao> devolucoes) {

    public PixDevolucaoHistorico {
        devolucoes = List.copyOf(devolucoes);
    }

    public record Devolucao(
            String refundId,
            BigDecimal valor,
            String motivo,
            String status,
            LocalDateTime criadaEm,
            Long transacaoDevolucaoId,
            Boolean lancamentosConciliados) {
    }
}

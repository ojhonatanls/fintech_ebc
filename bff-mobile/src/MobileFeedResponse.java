// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.bff;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

public record MobileFeedResponse(
        Instant geradoEm,
        BigDecimal saldoTotal,
        List<ContaResumo> contas,
        List<TransacaoResumo> ultimasTransacoes,
        List<PixDevolucaoResumo> pixDevolucoes) {

    public MobileFeedResponse {
        contas = List.copyOf(contas);
        ultimasTransacoes = List.copyOf(ultimasTransacoes);
        pixDevolucoes = List.copyOf(pixDevolucoes);
    }

    public record ContaResumo(
            Long contaId,
            String numero,
            String agencia,
            BigDecimal saldo,
            String status) {
    }

    public record TransacaoResumo(
            Long transacaoId,
            Long contaId,
            BigDecimal valor,
            String tipo,
            String descricao,
            LocalDateTime criadaEm) {
    }

    public record PixDevolucaoResumo(
            String refundId,
            Long transacaoOriginalId,
            Long transacaoDevolucaoId,
            BigDecimal valor,
            String status,
            LocalDateTime criadaEm) {
    }
}

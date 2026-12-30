// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.cartao;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public record FaturaCartaoPagamentoHistorico(
        UUID faturaId,
        BigDecimal valorTotal,
        BigDecimal valorPago,
        BigDecimal saldoDevedor,
        BigDecimal valorPagamentosPersistidos,
        boolean valorPagoReconciliado,
        long totalPagamentos,
        int pagina,
        int tamanhoPagina,
        List<Pagamento> pagamentos) {

    public FaturaCartaoPagamentoHistorico {
        pagamentos = List.copyOf(pagamentos);
    }

    public record Pagamento(
            Long transacaoId,
            BigDecimal valor,
            LocalDateTime processadoEm,
            boolean lancamentosConciliados) {
    }
}

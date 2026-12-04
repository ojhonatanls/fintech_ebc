package br.com.ebc.core.cartao;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

public record PagamentoFaturaResponse(
        UUID faturaId,
        Long transacaoId,
        BigDecimal valorPago,
        BigDecimal saldoDevedor,
        String status,
        LocalDateTime processadoEm,
        boolean jaProcessado) {
}

package br.com.ebc.core.emprestimo;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record PagamentoParcelaResponse(
        Long parcelaId,
        Long transacaoId,
        BigDecimal valorPago,
        String status,
        LocalDateTime processadoEm,
        boolean jaProcessado) {
}

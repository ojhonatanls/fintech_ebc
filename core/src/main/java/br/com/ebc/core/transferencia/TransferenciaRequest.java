package br.com.ebc.core.transferencia;

import java.math.BigDecimal;

public record TransferenciaRequest(
        String contaOrigem,
        String contaDestino,
        BigDecimal valor,
        String descricao
) {
}

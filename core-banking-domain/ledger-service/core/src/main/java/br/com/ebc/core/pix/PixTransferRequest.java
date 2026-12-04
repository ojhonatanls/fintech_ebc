package br.com.ebc.core.pix;

import java.math.BigDecimal;

public record PixTransferRequest(
        String contaOrigem,
        String chaveDestino,
        BigDecimal valor,
        String descricao
) {
}

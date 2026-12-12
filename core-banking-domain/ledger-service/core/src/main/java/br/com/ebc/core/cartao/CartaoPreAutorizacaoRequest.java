package br.com.ebc.core.cartao;

import java.math.BigDecimal;
import java.util.UUID;

public record CartaoPreAutorizacaoRequest(
        BigDecimal valor,
        String chaveRede,
        String descricao,
        UUID chaveIdempotencia,
        int validadeMinutos) {
}

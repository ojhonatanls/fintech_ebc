package br.com.ebc.core.cartao;

import java.math.BigDecimal;
import java.util.UUID;

public record CartaoContestacaoRequest(
        Long transacaoId,
        BigDecimal valor,
        String motivo,
        UUID chaveIdempotencia) {
}

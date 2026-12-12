package br.com.ebc.core.cartao;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

public record CartaoContestacaoResponse(
        UUID contestacaoId,
        Long transacaoOriginalId,
        Long cartaoId,
        BigDecimal valor,
        String status,
        String resolucao,
        LocalDateTime abertaEm,
        LocalDateTime decididaEm) {
}

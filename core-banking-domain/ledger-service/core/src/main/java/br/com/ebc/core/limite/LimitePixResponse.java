package br.com.ebc.core.limite;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record LimitePixResponse(
        Long contaId,
        BigDecimal limiteDiario,
        BigDecimal limiteNoturno,
        BigDecimal limiteDiarioPendente,
        LocalDateTime limiteDiarioEfetivoEm,
        BigDecimal limiteNoturnoPendente,
        LocalDateTime limiteNoturnoEfetivoEm) {
}

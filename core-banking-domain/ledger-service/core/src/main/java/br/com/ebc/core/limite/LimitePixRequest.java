package br.com.ebc.core.limite;

import java.math.BigDecimal;

public record LimitePixRequest(
        BigDecimal limiteDiario,
        BigDecimal limiteNoturno) {
}

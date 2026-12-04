package br.com.ebc.core.cartao;

import java.time.LocalDate;

public record FaturaFechamentoRequest(
        LocalDate periodoInicio,
        LocalDate periodoFim,
        LocalDate dataVencimento) {
}

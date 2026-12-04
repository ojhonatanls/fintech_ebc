package br.com.ebc.core.cartao;

import java.math.BigDecimal;
import java.util.UUID;

public record PagamentoFaturaRequest(BigDecimal valor, UUID chaveIdempotencia) {
}

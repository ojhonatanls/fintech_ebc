package br.com.ebc.core.cartao;

import java.math.BigDecimal;
import java.util.UUID;

public record CartaoCapturaRequest(BigDecimal valor, UUID capturaId) {
}

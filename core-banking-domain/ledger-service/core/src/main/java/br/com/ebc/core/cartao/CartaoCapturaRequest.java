package br.com.ebc.core.cartao;

import java.math.BigDecimal;
import java.util.UUID;

public record CartaoCapturaRequest(
        BigDecimal valor,
        UUID capturaId,
        String riskAssessmentDigest) {

    public CartaoCapturaRequest(BigDecimal valor, UUID capturaId) {
        this(valor, capturaId, null);
    }
}

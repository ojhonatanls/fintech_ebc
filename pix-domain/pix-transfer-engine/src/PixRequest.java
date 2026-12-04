package br.com.ebc.pix.engine;

import java.math.BigDecimal;

public class PixRequest {
    private String chavePix;
    private BigDecimal valor;

    public String getChavePix() {
        return chavePix;
    }

    public void setChavePix(String chavePix) {
        this.chavePix = chavePix;
    }

    public BigDecimal getValor() {
        return valor;
    }

    public void setValor(BigDecimal valor) {
        this.valor = valor;
    }
}

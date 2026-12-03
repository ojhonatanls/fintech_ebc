package br.com.ebc.core.dto;

import java.math.BigDecimal;

public class EmprestimoRequest {
    private Long contaId;
    private BigDecimal valor;
    private Integer parcelas;

    public Long getContaId() { return contaId; }
    public void setContaId(Long contaId) { this.contaId = contaId; }

    public BigDecimal getValor() { return valor; }
    public void setValor(BigDecimal valor) { this.valor = valor; }

    public Integer getParcelas() { return parcelas; }
    public void setParcelas(Integer parcelas) { this.parcelas = parcelas; }
}

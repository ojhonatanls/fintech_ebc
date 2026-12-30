// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.investimento;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "posicao_investimento")
public class PosicaoInvestimento {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "carteira_id")
    private Long carteiraId;

    @Column(name = "ativo_id")
    private Long ativoId;

    private Integer quantidade;

    @Column(name = "preco_medio")
    private BigDecimal precoMedio;

    @Column(name = "valor_atual")
    private BigDecimal valorAtual;

    @Column(name = "data_compra")
    private LocalDateTime dataCompra;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getCarteiraId() { return carteiraId; }
    public void setCarteiraId(Long carteiraId) { this.carteiraId = carteiraId; }
    public Long getAtivoId() { return ativoId; }
    public void setAtivoId(Long ativoId) { this.ativoId = ativoId; }
    public Integer getQuantidade() { return quantidade; }
    public void setQuantidade(Integer quantidade) { this.quantidade = quantidade; }
    public BigDecimal getPrecoMedio() { return precoMedio; }
    public void setPrecoMedio(BigDecimal precoMedio) { this.precoMedio = precoMedio; }
    public BigDecimal getValorAtual() { return valorAtual; }
    public void setValorAtual(BigDecimal valorAtual) { this.valorAtual = valorAtual; }
    public LocalDateTime getDataCompra() { return dataCompra; }
    public void setDataCompra(LocalDateTime dataCompra) { this.dataCompra = dataCompra; }
}

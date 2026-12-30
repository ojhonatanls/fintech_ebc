// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.transacao;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "transacao")
public class Transacao {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "conta_origem_id")
    private Long contaOrigemId;
    @Column(name = "conta_destino_id")
    private Long contaDestinoId;
    private BigDecimal valor;
    private String tipo;
    private String status;
    private String descricao;
    @Column(name = "nosso_numero")
    private String nossoNumero;
    @Column(name = "codigo_barras")
    private String codigoBarras;
    @Column(name = "emprestimo_id")
    private Long emprestimoId;
    @Column(name = "parcela_id")
    private Long parcelaId;
    @Column(name = "cartao_id")
    private Long cartaoId;
    @Column(name = "risk_assessment_digest", length = 64)
    private String riskAssessmentDigest;
    @Column(name = "fatura_id")
    private UUID faturaId;
    @Column(name = "chave_idempotencia")
    private UUID chaveIdempotencia;
    @Column(name = "criado_em")
    private LocalDateTime criadoEm;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getContaOrigemId() { return contaOrigemId; }
    public void setContaOrigemId(Long contaOrigemId) { this.contaOrigemId = contaOrigemId; }
    public Long getContaDestinoId() { return contaDestinoId; }
    public void setContaDestinoId(Long contaDestinoId) { this.contaDestinoId = contaDestinoId; }
    public BigDecimal getValor() { return valor; }
    public void setValor(BigDecimal valor) { this.valor = valor; }
    public String getTipo() { return tipo; }
    public void setTipo(String tipo) { this.tipo = tipo; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getDescricao() { return descricao; }
    public void setDescricao(String descricao) { this.descricao = descricao; }
    public String getNossoNumero() { return nossoNumero; }
    public void setNossoNumero(String nossoNumero) { this.nossoNumero = nossoNumero; }
    public String getCodigoBarras() { return codigoBarras; }
    public void setCodigoBarras(String codigoBarras) { this.codigoBarras = codigoBarras; }
    public Long getEmprestimoId() { return emprestimoId; }
    public void setEmprestimoId(Long emprestimoId) { this.emprestimoId = emprestimoId; }
    public Long getParcelaId() { return parcelaId; }
    public void setParcelaId(Long parcelaId) { this.parcelaId = parcelaId; }
    public Long getCartaoId() { return cartaoId; }
    public void setCartaoId(Long cartaoId) { this.cartaoId = cartaoId; }
    public String getRiskAssessmentDigest() { return riskAssessmentDigest; }
    public void setRiskAssessmentDigest(String riskAssessmentDigest) {
        this.riskAssessmentDigest = riskAssessmentDigest;
    }
    public UUID getFaturaId() { return faturaId; }
    public void setFaturaId(UUID faturaId) { this.faturaId = faturaId; }
    public UUID getChaveIdempotencia() { return chaveIdempotencia; }
    public void setChaveIdempotencia(UUID chaveIdempotencia) { this.chaveIdempotencia = chaveIdempotencia; }
    public LocalDateTime getCriadoEm() { return criadoEm; }
    public void setCriadoEm(LocalDateTime criadoEm) { this.criadoEm = criadoEm; }
}

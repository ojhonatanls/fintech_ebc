// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.cartao;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "cartao_pre_autorizacao_captura")
public class CartaoPreAutorizacaoCaptura {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "retencao_id", nullable = false)
    private Long retencaoId;
    @Column(name = "captura_id", nullable = false, unique = true)
    private UUID capturaId;
    @Column(nullable = false)
    private BigDecimal valor;
    @Column(name = "transacao_id")
    private Long transacaoId;
    @Column(name = "capturada_em", nullable = false)
    private LocalDateTime capturadaEm;
    @Column(name = "risk_assessment_digest", length = 64)
    private String riskAssessmentDigest;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getRetencaoId() { return retencaoId; }
    public void setRetencaoId(Long retencaoId) { this.retencaoId = retencaoId; }
    public UUID getCapturaId() { return capturaId; }
    public void setCapturaId(UUID capturaId) { this.capturaId = capturaId; }
    public BigDecimal getValor() { return valor; }
    public void setValor(BigDecimal valor) { this.valor = valor; }
    public Long getTransacaoId() { return transacaoId; }
    public void setTransacaoId(Long transacaoId) { this.transacaoId = transacaoId; }
    public LocalDateTime getCapturadaEm() { return capturadaEm; }
    public void setCapturadaEm(LocalDateTime capturadaEm) { this.capturadaEm = capturadaEm; }
    public String getRiskAssessmentDigest() { return riskAssessmentDigest; }
    public void setRiskAssessmentDigest(String riskAssessmentDigest) {
        this.riskAssessmentDigest = riskAssessmentDigest;
    }
}

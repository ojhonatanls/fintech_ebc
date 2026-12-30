// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "ledger_settlement_batch_item")
public class LedgerSettlementBatchItem {
    public static final String INCLUSO = "INCLUSO";
    public static final String CONFERIDO = "CONFERIDO";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "batch_id", nullable = false)
    private Long batchId;
    @Column(name = "transacao_id", nullable = false)
    private Long transacaoId;
    @Column(nullable = false)
    private String rail;
    @Column(nullable = false)
    private BigDecimal amount;
    @Column(name = "settled_at", nullable = false)
    private LocalDateTime settledAt;
    @Column(name = "risk_assessment_digest", length = 64)
    private String riskAssessmentDigest;
    @Column(nullable = false)
    private String status;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getBatchId() { return batchId; }
    public void setBatchId(Long batchId) { this.batchId = batchId; }
    public Long getTransacaoId() { return transacaoId; }
    public void setTransacaoId(Long transacaoId) { this.transacaoId = transacaoId; }
    public String getRail() { return rail; }
    public void setRail(String rail) { this.rail = rail; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
    public LocalDateTime getSettledAt() { return settledAt; }
    public void setSettledAt(LocalDateTime settledAt) { this.settledAt = settledAt; }
    public String getRiskAssessmentDigest() { return riskAssessmentDigest; }
    public void setRiskAssessmentDigest(String riskAssessmentDigest) {
        this.riskAssessmentDigest = riskAssessmentDigest;
    }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}

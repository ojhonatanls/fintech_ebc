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
import java.util.UUID;

@Entity
@Table(name = "ledger_settlement_reconciliation_line")
public class LedgerSettlementReconciliationLine {

    public static final String MATCHED = "CONFERIDO";
    public static final String DUPLICATE_REFERENCE = "DUPLICATE_REFERENCE";
    public static final String MISSING_INTERNAL = "MISSING_INTERNAL";
    public static final String MISSING_BANK = "MISSING_BANK";
    public static final String RAIL_MISMATCH = "RAIL_MISMATCH";
    public static final String AMOUNT_MISMATCH = "AMOUNT_MISMATCH";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "reconciliation_id", nullable = false)
    private UUID reconciliationId;

    @Column(name = "transacao_id", nullable = false)
    private Long transacaoId;

    @Column(name = "expected_rail", length = 16)
    private String expectedRail;

    @Column(name = "observed_rail", length = 16)
    private String observedRail;

    @Column(name = "risk_assessment_digest", length = 64)
    private String riskAssessmentDigest;

    @Column(name = "expected_amount", precision = 18, scale = 2)
    private BigDecimal expectedAmount;

    @Column(name = "observed_amount", precision = 18, scale = 2)
    private BigDecimal observedAmount;

    @Column(name = "observed_count", nullable = false)
    private int observedCount;

    @Column(name = "variance", nullable = false, precision = 18, scale = 2)
    private BigDecimal variance;

    @Column(name = "outcome", nullable = false, length = 32)
    private String outcome;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public UUID getReconciliationId() { return reconciliationId; }
    public void setReconciliationId(UUID reconciliationId) { this.reconciliationId = reconciliationId; }
    public Long getTransacaoId() { return transacaoId; }
    public void setTransacaoId(Long transacaoId) { this.transacaoId = transacaoId; }
    public String getExpectedRail() { return expectedRail; }
    public void setExpectedRail(String expectedRail) { this.expectedRail = expectedRail; }
    public String getObservedRail() { return observedRail; }
    public void setObservedRail(String observedRail) { this.observedRail = observedRail; }
    public String getRiskAssessmentDigest() { return riskAssessmentDigest; }
    public void setRiskAssessmentDigest(String riskAssessmentDigest) {
        this.riskAssessmentDigest = riskAssessmentDigest;
    }
    public BigDecimal getExpectedAmount() { return expectedAmount; }
    public void setExpectedAmount(BigDecimal expectedAmount) { this.expectedAmount = expectedAmount; }
    public BigDecimal getObservedAmount() { return observedAmount; }
    public void setObservedAmount(BigDecimal observedAmount) { this.observedAmount = observedAmount; }
    public int getObservedCount() { return observedCount; }
    public void setObservedCount(int observedCount) { this.observedCount = observedCount; }
    public BigDecimal getVariance() { return variance; }
    public void setVariance(BigDecimal variance) { this.variance = variance; }
    public String getOutcome() { return outcome; }
    public void setOutcome(String outcome) { this.outcome = outcome; }
}

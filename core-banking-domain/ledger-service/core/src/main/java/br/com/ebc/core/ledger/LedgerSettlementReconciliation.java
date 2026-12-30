// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "ledger_settlement_reconciliation")
public class LedgerSettlementReconciliation {

    public static final String RECONCILED = "RECONCILED";
    public static final String DIVERGENT = "DIVERGENT";

    @Id
    @Column(name = "reconciliation_id", nullable = false)
    private UUID reconciliationId;

    @Column(name = "batch_id", nullable = false)
    private Long batchId;

    @Column(name = "submission_id", nullable = false)
    private UUID submissionId;

    @Column(name = "input_digest", nullable = false, length = 64)
    private String inputDigest;

    @Column(name = "source_digest", nullable = false, length = 64)
    private String sourceDigest;

    @Column(name = "outbox_event_id", nullable = false, unique = true)
    private UUID outboxEventId;

    @Column(name = "expected_count", nullable = false)
    private int expectedCount;

    @Column(name = "observed_count", nullable = false)
    private int observedCount;

    @Column(name = "matched_count", nullable = false)
    private int matchedCount;

    @Column(name = "expected_volume", nullable = false, precision = 18, scale = 2)
    private BigDecimal expectedVolume;

    @Column(name = "observed_volume", nullable = false, precision = 18, scale = 2)
    private BigDecimal observedVolume;

    @Column(name = "matched_volume", nullable = false, precision = 18, scale = 2)
    private BigDecimal matchedVolume;

    @Column(name = "net_variance", nullable = false, precision = 18, scale = 2)
    private BigDecimal netVariance;

    @Column(name = "status", nullable = false, length = 16)
    private String status;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    public UUID getReconciliationId() { return reconciliationId; }
    public void setReconciliationId(UUID reconciliationId) { this.reconciliationId = reconciliationId; }
    public Long getBatchId() { return batchId; }
    public void setBatchId(Long batchId) { this.batchId = batchId; }
    public UUID getSubmissionId() { return submissionId; }
    public void setSubmissionId(UUID submissionId) { this.submissionId = submissionId; }
    public String getInputDigest() { return inputDigest; }
    public void setInputDigest(String inputDigest) { this.inputDigest = inputDigest; }
    public String getSourceDigest() { return sourceDigest; }
    public void setSourceDigest(String sourceDigest) { this.sourceDigest = sourceDigest; }
    public UUID getOutboxEventId() { return outboxEventId; }
    public void setOutboxEventId(UUID outboxEventId) { this.outboxEventId = outboxEventId; }
    public int getExpectedCount() { return expectedCount; }
    public void setExpectedCount(int expectedCount) { this.expectedCount = expectedCount; }
    public int getObservedCount() { return observedCount; }
    public void setObservedCount(int observedCount) { this.observedCount = observedCount; }
    public int getMatchedCount() { return matchedCount; }
    public void setMatchedCount(int matchedCount) { this.matchedCount = matchedCount; }
    public BigDecimal getExpectedVolume() { return expectedVolume; }
    public void setExpectedVolume(BigDecimal expectedVolume) { this.expectedVolume = expectedVolume; }
    public BigDecimal getObservedVolume() { return observedVolume; }
    public void setObservedVolume(BigDecimal observedVolume) { this.observedVolume = observedVolume; }
    public BigDecimal getMatchedVolume() { return matchedVolume; }
    public void setMatchedVolume(BigDecimal matchedVolume) { this.matchedVolume = matchedVolume; }
    public BigDecimal getNetVariance() { return netVariance; }
    public void setNetVariance(BigDecimal netVariance) { this.netVariance = netVariance; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}

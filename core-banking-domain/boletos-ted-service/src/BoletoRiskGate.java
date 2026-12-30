// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.boletos;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class BoletoRiskGate {

    private final RiskAssessmentProvider riskAssessmentProvider;

    public BoletoRiskGate(
            RiskAssessmentProvider riskAssessmentProvider) {
        this.riskAssessmentProvider = Objects.requireNonNull(
                riskAssessmentProvider,
                "riskAssessmentProvider");
    }

    public GateResult evaluate(IssuanceRequest request) {
        IssuanceRequest normalized = validate(request);
        List<GateTransition> transitions = new ArrayList<>();
        transitions.add(new GateTransition(
                IssuanceStage.RECEIVED,
                IssuanceStage.VALIDATED,
                "REQUEST_VALIDATED"));
        Map<String, Object> response = Objects.requireNonNull(
                riskAssessmentProvider.assess(normalized),
                "risk assessment provider returned an empty response");
        BoletoRiskAssessmentContract assessment =
                BoletoRiskAssessmentContract.fromMap(
                        response,
                        normalized.transactionId(),
                        normalized.amount(),
                        normalized.dueDate());
        transitions.add(new GateTransition(
                IssuanceStage.VALIDATED,
                IssuanceStage.RISK_ASSESSED,
                assessment.decision().name()));
        if (assessment.decision()
                == BoletoRiskAssessmentContract.Decision.DECLINE) {
            transitions.add(new GateTransition(
                    IssuanceStage.RISK_ASSESSED,
                    IssuanceStage.DECLINED,
                    assessment.reason()));
            return new GateResult(
                    normalized.transactionId(),
                    Outcome.DECLINED,
                    assessment.reason(),
                    assessment,
                    transitions);
        }
        if (assessment.decision()
                == BoletoRiskAssessmentContract.Decision.REVIEW) {
            transitions.add(new GateTransition(
                    IssuanceStage.RISK_ASSESSED,
                    IssuanceStage.MANUAL_REVIEW,
                    assessment.reason()));
            return new GateResult(
                    normalized.transactionId(),
                    Outcome.MANUAL_REVIEW,
                    assessment.reason(),
                    assessment,
                    transitions);
        }

        transitions.add(new GateTransition(
                IssuanceStage.RISK_ASSESSED,
                IssuanceStage.APPROVED_FOR_ISSUANCE,
                "RISK_APPROVED"));
        return new GateResult(
                normalized.transactionId(),
                Outcome.APPROVED,
                "BOLETO_RISK_APPROVED",
                assessment,
                transitions);
    }

    private IssuanceRequest validate(IssuanceRequest request) {
        Objects.requireNonNull(request, "request");
        String transactionId = requiredText(
                request.transactionId(),
                "transactionId",
                128);
        String beneficiary = requiredText(
                request.beneficiary(),
                "beneficiary",
                128);
        BigDecimal amount = Objects.requireNonNull(
                request.amount(),
                "amount");
        if (amount.signum() <= 0
                || amount.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException(
                    "amount must be positive with at most two decimal places");
        }
        LocalDate dueDate = Objects.requireNonNull(
                request.dueDate(),
                "dueDate");
        return new IssuanceRequest(
                transactionId,
                beneficiary,
                amount.setScale(2),
                dueDate);
    }

    private String requiredText(
            String value,
            String field,
            int maximumLength) {
        if (value == null
                || value.isBlank()
                || value.length() > maximumLength) {
            throw new IllegalArgumentException(
                    field + " must be a non-empty bounded string");
        }
        return value.trim();
    }

    @FunctionalInterface
    public interface RiskAssessmentProvider {
        Map<String, Object> assess(IssuanceRequest request);
    }

    public record IssuanceRequest(
            String transactionId,
            String beneficiary,
            BigDecimal amount,
            LocalDate dueDate) {
    }

    public enum Outcome {
        APPROVED,
        MANUAL_REVIEW,
        DECLINED
    }

    public enum IssuanceStage {
        RECEIVED,
        VALIDATED,
        RISK_ASSESSED,
        APPROVED_FOR_ISSUANCE,
        MANUAL_REVIEW,
        DECLINED
    }

    public record GateTransition(
            IssuanceStage from,
            IssuanceStage to,
            String reason) {

        public GateTransition {
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
            Objects.requireNonNull(reason, "reason");
        }
    }

    public record GateResult(
            String transactionId,
            Outcome outcome,
            String reason,
            BoletoRiskAssessmentContract assessment,
            List<GateTransition> transitions) {

        public GateResult {
            Objects.requireNonNull(transactionId, "transactionId");
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(reason, "reason");
            Objects.requireNonNull(assessment, "assessment");
            transitions = List.copyOf(transitions);
            if (transitions.isEmpty()) {
                throw new IllegalArgumentException(
                        "risk gate result must contain transitions");
            }
        }
    }
}

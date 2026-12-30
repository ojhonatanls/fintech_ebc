// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.credit.limit;

import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

@Service
public class CardLimitEvaluatorService {

    private static final int MINIMUM_APPROVAL_SCORE = 720;
    private static final int MAXIMUM_SCORE = 1000;
    private static final BigDecimal MAXIMUM_UTILIZATION = new BigDecimal("0.60");
    private static final BigDecimal INCOME_MULTIPLIER = new BigDecimal("3");
    private static final BigDecimal PORTFOLIO_LIMIT = new BigDecimal("50000.00");

    public LimitEvaluation evaluate(LimitRequest request) {
        Objects.requireNonNull(request, "Os dados de avaliação do cartão devem ser informados.");
        if (request.cardId() == null || request.cardId().isBlank()) {
            throw new IllegalArgumentException("O identificador do cartão deve ser informado.");
        }

        BigDecimal currentLimit = money(request.currentLimit(), "O limite atual");
        BigDecimal requestedLimit = money(request.requestedLimit(), "O limite solicitado");
        BigDecimal monthlyIncome = money(request.monthlyIncome(), "A renda mensal");
        BigDecimal utilization = request.utilization();
        if (currentLimit.signum() < 0 || requestedLimit.signum() <= 0 || monthlyIncome.signum() <= 0) {
            throw new IllegalArgumentException("Limites e renda devem conter valores válidos.");
        }
        if (request.creditScore() < 0 || request.creditScore() > MAXIMUM_SCORE) {
            throw new IllegalArgumentException("O score de crédito deve estar entre zero e mil.");
        }
        if (utilization == null || utilization.signum() < 0
                || utilization.compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("A utilização deve estar entre zero e um.");
        }

        if (request.suspectedFraud() || request.cardReportedLostOrStolen()) {
            return new LimitEvaluation(
                    Decision.PREVENTIVE_BLOCK, currentLimit, true, Reason.SECURITY_ALERT);
        }
        if (!request.identityVerified()) {
            return new LimitEvaluation(
                    Decision.MAINTAIN_LIMIT, currentLimit, false, Reason.IDENTITY_NOT_VERIFIED);
        }
        if (request.daysPastDue() > 0) {
            return new LimitEvaluation(
                    Decision.MAINTAIN_LIMIT, currentLimit, false, Reason.PAST_DUE_BALANCE);
        }
        if (request.creditScore() < MINIMUM_APPROVAL_SCORE) {
            return new LimitEvaluation(
                    Decision.MAINTAIN_LIMIT, currentLimit, false, Reason.SCORE_BELOW_THRESHOLD);
        }
        if (utilization.compareTo(MAXIMUM_UTILIZATION) > 0) {
            return new LimitEvaluation(
                    Decision.MAINTAIN_LIMIT, currentLimit, false, Reason.HIGH_UTILIZATION);
        }
        if (requestedLimit.compareTo(currentLimit) <= 0) {
            return new LimitEvaluation(
                    Decision.MAINTAIN_LIMIT, currentLimit, false, Reason.NO_INCREASE_REQUESTED);
        }

        BigDecimal incomeBasedLimit = monthlyIncome.multiply(INCOME_MULTIPLIER)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal approvedLimit = requestedLimit.min(incomeBasedLimit).min(PORTFOLIO_LIMIT)
                .setScale(2, RoundingMode.HALF_UP);
        if (approvedLimit.compareTo(currentLimit) <= 0) {
            return new LimitEvaluation(
                    Decision.MAINTAIN_LIMIT, currentLimit, false, Reason.CAPACITY_NOT_INCREASED);
        }
        return new LimitEvaluation(
                Decision.INCREASE_APPROVED, approvedLimit, false, Reason.RISK_CRITERIA_MET);
    }

    private BigDecimal money(BigDecimal value, String field) {
        if (value == null || value.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException(field + " deve ser informado com precisão monetária.");
        }
        return value.setScale(2, RoundingMode.UNNECESSARY);
    }

    public enum Decision {
        INCREASE_APPROVED,
        MAINTAIN_LIMIT,
        PREVENTIVE_BLOCK
    }

    public enum Reason {
        RISK_CRITERIA_MET,
        SECURITY_ALERT,
        IDENTITY_NOT_VERIFIED,
        PAST_DUE_BALANCE,
        SCORE_BELOW_THRESHOLD,
        HIGH_UTILIZATION,
        NO_INCREASE_REQUESTED,
        CAPACITY_NOT_INCREASED
    }

    public record LimitRequest(
            String cardId,
            BigDecimal currentLimit,
            BigDecimal requestedLimit,
            BigDecimal monthlyIncome,
            int creditScore,
            BigDecimal utilization,
            int daysPastDue,
            boolean identityVerified,
            boolean suspectedFraud,
            boolean cardReportedLostOrStolen) {
    }

    public record LimitEvaluation(
            Decision decision,
            BigDecimal resultingLimit,
            boolean blockCard,
            Reason reason) {
    }
}

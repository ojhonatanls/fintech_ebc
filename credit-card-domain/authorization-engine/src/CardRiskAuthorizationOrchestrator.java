// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.credit.auth;

import br.com.ebc.credit.network.MastercardGateway;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public final class CardRiskAuthorizationOrchestrator {

    private static final int MAXIMUM_RISK_SCORE = 1000;
    private static final int REVIEW_SCORE_THRESHOLD = 300;
    private static final String SCHEMA_VERSION = "1.0";
    private static final Pattern ASSESSMENT_DIGEST_PATTERN =
            Pattern.compile("[0-9a-f]{64}");
    private static final Map<AuthorizationStage, EnumSet<AuthorizationStage>>
            ALLOWED_TRANSITIONS = transitions();

    private final AuthorizationEngine authorizationEngine;
    private final MastercardGateway mastercardGateway;
    private final Clock clock;

    public CardRiskAuthorizationOrchestrator(
            AuthorizationEngine authorizationEngine,
            MastercardGateway mastercardGateway) {
        this(authorizationEngine, mastercardGateway, Clock.systemUTC());
    }

    CardRiskAuthorizationOrchestrator(
            AuthorizationEngine authorizationEngine,
            MastercardGateway mastercardGateway,
            Clock clock) {
        this.authorizationEngine = Objects.requireNonNull(
                authorizationEngine,
                "O motor local de autorização deve ser informado.");
        this.mastercardGateway = Objects.requireNonNull(
                mastercardGateway,
                "O gateway de cartões deve ser informado.");
        this.clock = Objects.requireNonNull(clock, "O relógio deve ser informado.");
    }

    public AuthorizationResult authorize(
            RiskAuthorizationRequest request,
            RiskAssessmentContract riskAssessment) {
        validateRequest(request);
        RiskAssessmentContract assessment = validateAssessment(
                request, riskAssessment);
        AuthorizationTrace trace = new AuthorizationTrace(clock);
        trace.move(AuthorizationStage.CONTRACT_VALIDATED, "CONTRATO_VALIDADO");

        BigDecimal remoteRiskScore = normalizeRiskScore(assessment.score());
        if (assessment.decision() == RiskDecision.DECLINE) {
            trace.move(AuthorizationStage.RISK_DECLINED, assessment.reason());
            return result(
                    request,
                    AuthorizationOutcome.DECLINED,
                    assessment.reason(),
                    null,
                    remoteRiskScore,
                    assessment,
                    trace);
        }
        if (assessment.decision() == RiskDecision.REVIEW) {
            trace.move(AuthorizationStage.RISK_REVIEW, assessment.reason());
            return result(
                    request,
                    AuthorizationOutcome.MANUAL_REVIEW,
                    assessment.reason(),
                    null,
                    remoteRiskScore,
                    assessment,
                    trace);
        }

        trace.move(AuthorizationStage.RISK_APPROVED, "RISCO_COMPLIANCE_APROVADO");
        AuthorizationDecision localDecision = authorizationEngine.avaliarTransacao(
                request.cardToken(),
                request.amount(),
                request.merchantCategory());
        if (!localDecision.autorizada()) {
            trace.move(
                    AuthorizationStage.LOCAL_DECLINED,
                    localDecision.motivo());
            return result(
                    request,
                    AuthorizationOutcome.DECLINED,
                    localDecision.motivo(),
                    null,
                    maximum(remoteRiskScore, localDecision.scoreRisco()),
                    assessment,
                    trace);
        }

        BigDecimal combinedRiskScore = maximum(
                remoteRiskScore,
                localDecision.scoreRisco());
        trace.move(AuthorizationStage.LOCAL_APPROVED, "MOTOR_LOCAL_APROVADO");
        trace.move(AuthorizationStage.NETWORK_PENDING, "ENVIO_PARA_REDE");

        MastercardGateway.AuthorizationResponse networkResponse =
                mastercardGateway.authorize(
                        request.cardToken(),
                        request.amount());
        if (!networkResponse.approved()) {
            trace.move(
                    AuthorizationStage.NETWORK_DECLINED,
                    networkResponse.responseCode());
            return result(
                    request,
                    AuthorizationOutcome.DECLINED,
                    networkResponse.responseCode(),
                    null,
                    combinedRiskScore,
                    assessment,
                    trace);
        }
        if (networkResponse.authorizationCode() == null
                || networkResponse.authorizationCode().isBlank()) {
            throw new IllegalStateException(
                    "A rede aprovou a transação sem código de autorização.");
        }

        trace.move(AuthorizationStage.AUTHORIZED, "AUTORIZACAO_APROVADA");
        return result(
                request,
                AuthorizationOutcome.AUTHORIZED,
                "AUTORIZACAO_APROVADA",
                networkResponse.authorizationCode(),
                combinedRiskScore,
                assessment,
                trace);
    }

    private AuthorizationResult result(
            RiskAuthorizationRequest request,
            AuthorizationOutcome outcome,
            String reason,
            String authorizationCode,
            BigDecimal riskScore,
            RiskAssessmentContract assessment,
            AuthorizationTrace trace) {
        return new AuthorizationResult(
                request.transactionId().trim(),
                outcome,
                reason,
                authorizationCode,
                riskScore,
                assessment.decision(),
                assessment.reason(),
                assessment.factors(),
                assessment.alertTypes(),
                trace.transitions(),
                assessment.assessmentDigest());
    }

    private void validateRequest(RiskAuthorizationRequest request) {
        Objects.requireNonNull(
                request,
                "A solicitação de autorização deve ser informada.");
        requiredText(request.transactionId(), "transactionId");
        requiredText(request.cardToken(), "cardToken");
        Objects.requireNonNull(request.amount(), "amount");
        requiredText(request.merchantCategory(), "merchantCategory");
    }

    private RiskAssessmentContract validateAssessment(
            RiskAuthorizationRequest request,
            RiskAssessmentContract assessment) {
        Objects.requireNonNull(
                assessment,
                "A avaliação de risco deve ser informada.");
        String normalizedExpected = request.transactionId().trim();
        String normalizedActual = requiredText(
                assessment.transactionId(), "transactionId");
        if (!normalizedExpected.equals(normalizedActual)) {
            throw new IllegalArgumentException(
                    "A avaliação de risco pertence a outra transação.");
        }
        if (assessment.assessmentAmount() != null
                && assessment.assessmentAmount().compareTo(request.amount()) != 0) {
            throw new IllegalArgumentException(
                    "O valor da avaliação de risco diverge da autorização.");
        }
        if (assessment.score() < 0 || assessment.score() > MAXIMUM_RISK_SCORE) {
            throw new IllegalArgumentException(
                    "O score de risco deve estar entre zero e mil.");
        }
        if (assessment.reason() == null || assessment.reason().isBlank()) {
            throw new IllegalArgumentException(
                    "O motivo da avaliação de risco deve ser informado.");
        }
        validateComplianceEvidence(assessment);
        validateDecisionConsistency(assessment);
        return assessment;
    }

    private void validateComplianceEvidence(
            RiskAssessmentContract assessment) {
        Set<String> factors = new HashSet<>(assessment.factors());
        Set<String> alertTypes = new HashSet<>(assessment.alertTypes());
        if (factors.size() != assessment.factors().size()
                || alertTypes.size() != assessment.alertTypes().size()) {
            throw new IllegalArgumentException(
                    "A avaliação contém evidências de risco duplicadas.");
        }
        for (String alertType : alertTypes) {
            if (!factors.contains("AML_" + alertType)) {
                throw new IllegalArgumentException(
                        "A avaliação não contém o fator AML correspondente ao alerta.");
            }
        }
        for (String factor : factors) {
            if (factor.startsWith("AML_")
                    && !alertTypes.contains(factor.substring("AML_".length()))) {
                throw new IllegalArgumentException(
                        "A avaliação contém fator AML sem alerta correspondente.");
            }
        }
    }

    private void validateDecisionConsistency(
            RiskAssessmentContract assessment) {
        switch (assessment.decision()) {
            case APPROVE:
                if (assessment.requiresManualReview()
                        || assessment.score() >= REVIEW_SCORE_THRESHOLD
                        || !"CLEAR".equals(assessment.reason())
                        || !assessment.alertTypes().isEmpty()) {
                    throw new IllegalArgumentException(
                            "A avaliação aprovada contém sinais incompatíveis.");
                }
                break;
            case REVIEW:
                if (!assessment.requiresManualReview()
                        || !("FRAUD_REVIEW".equals(assessment.reason())
                        || "AML_ALERT".equals(assessment.reason()))) {
                    throw new IllegalArgumentException(
                            "A avaliação de revisão contém sinais incompatíveis.");
                }
                break;
            case DECLINE:
                if (assessment.requiresManualReview()
                        || !("FRAUD_DECLINE".equals(assessment.reason())
                        || "RESTRICTED_PARTY".equals(assessment.reason()))) {
                    throw new IllegalArgumentException(
                            "A avaliação recusada contém sinais incompatíveis.");
                }
                break;
            default:
                throw new IllegalArgumentException(
                        "A decisão de risco não é suportada.");
        }
    }

    private BigDecimal normalizeRiskScore(int score) {
        return BigDecimal.valueOf(score, 3);
    }

    private BigDecimal maximum(BigDecimal first, BigDecimal second) {
        return first.compareTo(second) >= 0 ? first : second;
    }

    private String requiredText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(
                    field + " deve ser informado.");
        }
        return value.trim();
    }

    private static Map<AuthorizationStage, EnumSet<AuthorizationStage>>
            transitions() {
        EnumMap<AuthorizationStage, EnumSet<AuthorizationStage>> values =
                new EnumMap<>(AuthorizationStage.class);
        values.put(
                AuthorizationStage.RECEIVED,
                EnumSet.of(AuthorizationStage.CONTRACT_VALIDATED));
        values.put(
                AuthorizationStage.CONTRACT_VALIDATED,
                EnumSet.of(
                        AuthorizationStage.RISK_APPROVED,
                        AuthorizationStage.RISK_REVIEW,
                        AuthorizationStage.RISK_DECLINED));
        values.put(
                AuthorizationStage.RISK_APPROVED,
                EnumSet.of(
                        AuthorizationStage.LOCAL_APPROVED,
                        AuthorizationStage.LOCAL_DECLINED));
        values.put(
                AuthorizationStage.LOCAL_APPROVED,
                EnumSet.of(AuthorizationStage.NETWORK_PENDING));
        values.put(
                AuthorizationStage.NETWORK_PENDING,
                EnumSet.of(
                        AuthorizationStage.NETWORK_DECLINED,
                        AuthorizationStage.AUTHORIZED));
        return Collections.unmodifiableMap(values);
    }

    public enum RiskDecision {
        APPROVE,
        REVIEW,
        DECLINE;

        public static RiskDecision parse(String value) {
            if (value == null) {
                throw new IllegalArgumentException(
                        "decision deve ser uma string obrigatória.");
            }
            try {
                return RiskDecision.valueOf(value);
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException(
                        "decision não pertence ao contrato de risco.",
                        exception);
            }
        }
    }

    public enum AuthorizationOutcome {
        AUTHORIZED,
        MANUAL_REVIEW,
        DECLINED
    }

    public enum AuthorizationStage {
        RECEIVED,
        CONTRACT_VALIDATED,
        RISK_APPROVED,
        RISK_REVIEW,
        RISK_DECLINED,
        LOCAL_APPROVED,
        LOCAL_DECLINED,
        NETWORK_PENDING,
        NETWORK_DECLINED,
        AUTHORIZED
    }

    public record RiskAuthorizationRequest(
            String transactionId,
            String cardToken,
            BigDecimal amount,
            String merchantCategory) {
    }

    public record RiskAssessmentContract(
            String transactionId,
            RiskDecision decision,
            int score,
            String reason,
            List<String> factors,
            List<String> alertTypes,
            boolean requiresManualReview,
            String assessmentDigest,
            BigDecimal assessmentAmount) {

        public RiskAssessmentContract(
                String transactionId,
                RiskDecision decision,
                int score,
                String reason,
                List<String> factors,
                List<String> alertTypes,
                boolean requiresManualReview) {
            this(
                    transactionId,
                    decision,
                    score,
                    reason,
                    factors,
                    alertTypes,
                    requiresManualReview,
                    null,
                    null);
        }

        public RiskAssessmentContract(
                String transactionId,
                RiskDecision decision,
                int score,
                String reason,
                List<String> factors,
                List<String> alertTypes,
                boolean requiresManualReview,
                String assessmentDigest) {
            this(
                    transactionId,
                    decision,
                    score,
                    reason,
                    factors,
                    alertTypes,
                    requiresManualReview,
                    assessmentDigest,
                    null);
        }

        public RiskAssessmentContract {
            if (transactionId == null || transactionId.isBlank()) {
                throw new IllegalArgumentException(
                        "transactionId deve ser uma string obrigatória.");
            }
            Objects.requireNonNull(decision, "decision");
            if (reason == null || reason.isBlank()) {
                throw new IllegalArgumentException(
                        "reason deve ser uma string obrigatória.");
            }
            factors = immutableTextList(factors, "factors");
            alertTypes = immutableTextList(alertTypes, "alertTypes");
            if (assessmentDigest != null
                    && !ASSESSMENT_DIGEST_PATTERN.matcher(assessmentDigest).matches()) {
                throw new IllegalArgumentException(
                        "assessmentDigest deve conter 64 caracteres hexadecimais.");
            }
            if (assessmentAmount != null
                    && (assessmentAmount.signum() <= 0
                    || assessmentAmount.stripTrailingZeros().scale() > 2)) {
                throw new IllegalArgumentException(
                        "assessmentAmount deve ser positivo e conter centavos.");
            }
        }

        public static RiskAssessmentContract fromMap(
                Map<String, ?> payload) {
            Objects.requireNonNull(
                    payload,
                    "A avaliação serializada deve ser informada.");
            Object schemaVersion = payload.get("schemaVersion");
            if (schemaVersion != null
                    && !SCHEMA_VERSION.equals(schemaVersion)) {
                throw new IllegalArgumentException(
                        "schemaVersion incompatível com o contrato de risco.");
            }
            return new RiskAssessmentContract(
                    requiredPayloadText(payload, "transactionId"),
                    RiskDecision.parse(
                            requiredPayloadText(payload, "decision")),
                    requiredPayloadInteger(payload, "score"),
                    requiredPayloadText(payload, "reason"),
                    requiredPayloadTextList(payload, "factors"),
                    requiredPayloadTextList(payload, "alertTypes"),
                    requiredPayloadBoolean(
                            payload, "requiresManualReview"),
                    optionalPayloadDigest(payload, "assessmentDigest"),
                    optionalPayloadAmount(payload, "assessmentAmount"));
        }

        public Map<String, Object> asMap() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("transactionId", transactionId);
            result.put("decision", decision.name());
            result.put("score", score);
            result.put("reason", reason);
            result.put("factors", factors);
            result.put("alertTypes", alertTypes);
            result.put("requiresManualReview", requiresManualReview);
            if (assessmentDigest != null) {
                result.put("assessmentDigest", assessmentDigest);
            }
            if (assessmentAmount != null) {
                result.put("assessmentAmount", assessmentAmount.toPlainString());
            }
            return Collections.unmodifiableMap(result);
        }

        private static BigDecimal optionalPayloadAmount(
                Map<String, ?> payload,
                String field) {
            Object value = payload.get(field);
            if (value == null) {
                return null;
            }
            if (!(value instanceof String) && !(value instanceof Number)) {
                throw new IllegalArgumentException(
                        field + " deve ser um valor monetário.");
            }
            try {
                return new BigDecimal(value.toString());
            } catch (NumberFormatException exception) {
                throw new IllegalArgumentException(
                        field + " deve ser um valor monetário.",
                        exception);
            }
        }

        private static String optionalPayloadDigest(
                Map<String, ?> payload,
                String field) {
            Object value = payload.get(field);
            if (value == null) {
                return null;
            }
            if (!(value instanceof String digest)
                    || !ASSESSMENT_DIGEST_PATTERN.matcher(digest).matches()) {
                throw new IllegalArgumentException(
                        field + " deve conter 64 caracteres hexadecimais.");
            }
            return digest;
        }

        private static String requiredPayloadText(
                Map<String, ?> payload,
                String field) {
            Object value = payload.get(field);
            if (!(value instanceof String text) || text.isBlank()) {
                throw new IllegalArgumentException(
                        field + " deve ser uma string obrigatória.");
            }
            return text;
        }

        private static int requiredPayloadInteger(
                Map<String, ?> payload,
                String field) {
            Object value = payload.get(field);
            if (!(value instanceof Number number)) {
                throw new IllegalArgumentException(
                        field + " deve ser um inteiro.");
            }
            try {
                if (number instanceof BigDecimal decimal) {
                    return decimal.intValueExact();
                }
                if (number instanceof BigInteger integer) {
                    return integer.intValueExact();
                }
                long longValue = number.longValue();
                if (longValue < Integer.MIN_VALUE
                        || longValue > Integer.MAX_VALUE
                        || number.doubleValue() != (double) longValue) {
                    throw new ArithmeticException("not an exact integer");
                }
                return (int) longValue;
            } catch (ArithmeticException exception) {
                throw new IllegalArgumentException(
                        field + " deve ser um inteiro válido.",
                        exception);
            }
        }

        private static boolean requiredPayloadBoolean(
                Map<String, ?> payload,
                String field) {
            Object value = payload.get(field);
            if (!(value instanceof Boolean result)) {
                throw new IllegalArgumentException(
                        field + " deve ser booleano.");
            }
            return result;
        }

        private static List<String> requiredPayloadTextList(
                Map<String, ?> payload,
                String field) {
            Object value = payload.get(field);
            if (!(value instanceof Collection<?> values)) {
                throw new IllegalArgumentException(
                        field + " deve ser uma lista.");
            }
            List<String> result = new ArrayList<>(values.size());
            for (Object item : values) {
                if (!(item instanceof String text) || text.isBlank()) {
                    throw new IllegalArgumentException(
                            field + " contém um valor inválido.");
                }
                result.add(text);
            }
            return List.copyOf(result);
        }

        private static List<String> immutableTextList(
                List<String> values,
                String field) {
            Objects.requireNonNull(values, field);
            List<String> result = new ArrayList<>(values.size());
            for (String value : values) {
                if (value == null || value.isBlank()) {
                    throw new IllegalArgumentException(
                            field + " contém um valor inválido.");
                }
                result.add(value);
            }
            return List.copyOf(result);
        }
    }

    public record AuthorizationTransition(
            AuthorizationStage from,
            AuthorizationStage to,
            String reason,
            Instant occurredAt) {

        public AuthorizationTransition {
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
            Objects.requireNonNull(reason, "reason");
            Objects.requireNonNull(occurredAt, "occurredAt");
        }

        public Map<String, Object> asMap() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("from", from == null ? null : from.name());
            result.put("to", to.name());
            result.put("reason", reason);
            result.put("occurredAt", occurredAt.toString());
            return Collections.unmodifiableMap(result);
        }
    }

    public record AuthorizationResult(
            String transactionId,
            AuthorizationOutcome outcome,
            String reason,
            String authorizationCode,
            BigDecimal riskScore,
            RiskDecision riskDecision,
            String riskReason,
            List<String> riskFactors,
            List<String> alertTypes,
            List<AuthorizationTransition> transitions,
            String riskAssessmentDigest) {

        public AuthorizationResult(
                String transactionId,
                AuthorizationOutcome outcome,
                String reason,
                String authorizationCode,
                BigDecimal riskScore,
                RiskDecision riskDecision,
                String riskReason,
                List<String> riskFactors,
                List<String> alertTypes,
                List<AuthorizationTransition> transitions) {
            this(
                    transactionId,
                    outcome,
                    reason,
                    authorizationCode,
                    riskScore,
                    riskDecision,
                    riskReason,
                    riskFactors,
                    alertTypes,
                    transitions,
                    null);
        }

        public AuthorizationResult {
            Objects.requireNonNull(transactionId, "transactionId");
            Objects.requireNonNull(outcome, "outcome");
            Objects.requireNonNull(reason, "reason");
            Objects.requireNonNull(riskScore, "riskScore");
            Objects.requireNonNull(riskDecision, "riskDecision");
            Objects.requireNonNull(riskReason, "riskReason");
            riskFactors = List.copyOf(riskFactors);
            alertTypes = List.copyOf(alertTypes);
            transitions = List.copyOf(transitions);
            if (riskAssessmentDigest != null
                    && !ASSESSMENT_DIGEST_PATTERN.matcher(riskAssessmentDigest).matches()) {
                throw new IllegalArgumentException(
                        "riskAssessmentDigest deve conter 64 caracteres hexadecimais.");
            }
            if (transitions.isEmpty()) {
                throw new IllegalArgumentException(
                        "A autorização deve registrar ao menos uma transição.");
            }
        }

        public boolean authorized() {
            return outcome == AuthorizationOutcome.AUTHORIZED;
        }

        public boolean requiresManualReview() {
            return outcome == AuthorizationOutcome.MANUAL_REVIEW;
        }

        public AuthorizationStage finalStage() {
            return transitions.get(transitions.size() - 1).to();
        }

        public Map<String, Object> asMap() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("transactionId", transactionId);
            result.put("outcome", outcome.name());
            result.put("reason", reason);
            result.put("authorizationCode", authorizationCode);
            result.put("riskScore", riskScore);
            result.put("riskDecision", riskDecision.name());
            result.put("riskReason", riskReason);
            result.put("riskFactors", riskFactors);
            result.put("alertTypes", alertTypes);
            if (riskAssessmentDigest != null) {
                result.put("riskAssessmentDigest", riskAssessmentDigest);
            }
            result.put(
                    "transitions",
                    transitions.stream()
                            .map(AuthorizationTransition::asMap)
                            .toList());
            return Collections.unmodifiableMap(result);
        }
    }

    private static final class AuthorizationTrace {

        private final Clock clock;
        private final List<AuthorizationTransition> transitions =
                new ArrayList<>();
        private AuthorizationStage current = AuthorizationStage.RECEIVED;

        private AuthorizationTrace(Clock clock) {
            this.clock = clock;
        }

        private void move(AuthorizationStage next, String reason) {
            Objects.requireNonNull(next, "next");
            if (reason == null || reason.isBlank()) {
                throw new IllegalArgumentException(
                        "O motivo da transição deve ser informado.");
            }
            EnumSet<AuthorizationStage> allowed =
                    ALLOWED_TRANSITIONS.get(current);
            if (allowed == null || !allowed.contains(next)) {
                throw new IllegalStateException(
                        "Transição de autorização não permitida: "
                                + current + " -> " + next);
            }
            transitions.add(new AuthorizationTransition(
                    current,
                    next,
                    reason,
                    Instant.now(clock)));
            current = next;
        }

        private List<AuthorizationTransition> transitions() {
            return List.copyOf(transitions);
        }
    }
}

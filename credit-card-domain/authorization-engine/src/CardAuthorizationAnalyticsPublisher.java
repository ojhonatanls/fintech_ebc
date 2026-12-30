// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.credit.auth;

import br.com.ebc.credit.auth.CardRiskAuthorizationOrchestrator.AuthorizationOutcome;
import br.com.ebc.credit.auth.CardRiskAuthorizationOrchestrator.AuthorizationResult;
import br.com.ebc.credit.auth.CardRiskAuthorizationOrchestrator.AuthorizationStage;
import br.com.ebc.credit.auth.CardRiskAuthorizationOrchestrator.RiskAuthorizationRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

public final class CardAuthorizationAnalyticsPublisher {

    private static final String SCHEMA_VERSION = "1.0";
    private static final String EVENT_TYPE = "CARD_AUTHORIZATION_DECIDED";
    private static final String CURRENCY = "BRL";

    private final EventTransport transport;
    private final Clock clock;
    private final Supplier<String> eventIdSupplier;

    public CardAuthorizationAnalyticsPublisher(EventTransport transport) {
        this(transport, Clock.systemUTC(), () -> UUID.randomUUID().toString());
    }

    CardAuthorizationAnalyticsPublisher(
            EventTransport transport,
            Clock clock,
            Supplier<String> eventIdSupplier) {
        this.transport = Objects.requireNonNull(transport, "transport");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.eventIdSupplier = Objects.requireNonNull(
                eventIdSupplier,
                "eventIdSupplier");
    }

    public Map<String, Object> publish(
            RiskAuthorizationRequest request,
            AuthorizationResult result) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(result, "result");
        String transactionId = requiredText(
                request.transactionId(),
                "transactionId");
        if (!transactionId.equals(requiredText(
                result.transactionId(),
                "result.transactionId"))) {
            throw new IllegalArgumentException(
                    "A decisão pertence a outra transação.");
        }
        String merchantCategory = requiredText(
                request.merchantCategory(),
                "merchantCategory");
        if (!merchantCategory.matches("\\d{4}")) {
            throw new IllegalArgumentException(
                    "merchantCategory deve conter quatro dígitos.");
        }
        String amount = canonicalAmount(request.amount());
        String riskScore = canonicalRiskScore(result.riskScore());
        String eventId = requiredText(eventIdSupplier.get(), "eventId");
        List<String> stagePath = stagePath(result);
        List<String> riskFactors = textList(result.riskFactors(), "riskFactors");
        List<String> alertTypes = textList(result.alertTypes(), "alertTypes");
        String decision = result.outcome().name();
        boolean requiresManualReview = result.requiresManualReview();
        validateOutcome(
                result.outcome(),
                result.riskDecision(),
                requiresManualReview,
                stagePath.get(stagePath.size() - 1));

        Map<String, Object> event = new LinkedHashMap<>();
        event.put("schemaVersion", SCHEMA_VERSION);
        event.put("eventType", EVENT_TYPE);
        event.put("eventId", eventId);
        event.put("transactionId", transactionId);
        event.put("occurredAt", clock.instant().toString());
        event.put("amount", amount);
        event.put("currency", CURRENCY);
        event.put("merchantCategory", merchantCategory);
        event.put("decision", decision);
        event.put("reason", requiredText(result.reason(), "reason"));
        event.put("riskDecision", result.riskDecision().name());
        event.put("riskScore", riskScore);
        event.put("requiresManualReview", requiresManualReview);
        event.put("finalStage", stagePath.get(stagePath.size() - 1));
        event.put("stagePath", stagePath);
        event.put("riskFactors", riskFactors);
        event.put("alertTypes", alertTypes);
        if (result.riskAssessmentDigest() != null) {
            event.put("riskAssessmentDigest", result.riskAssessmentDigest());
        }
        event.put("sourceDigest", digest(event));
        Map<String, Object> immutableEvent = Map.copyOf(event);
        transport.publish(immutableEvent);
        return immutableEvent;
    }

    private List<String> stagePath(AuthorizationResult result) {
        List<String> values = new ArrayList<>();
        values.add(AuthorizationStage.RECEIVED.name());
        for (var transition : result.transitions()) {
            values.add(transition.to().name());
        }
        if (values.size() < 2) {
            throw new IllegalArgumentException(
                    "A autorização precisa conter uma trilha de estágios.");
        }
        return List.copyOf(values);
    }

    private List<String> textList(List<String> values, String field) {
        Objects.requireNonNull(values, field);
        if (values.size() > 64) {
            throw new IllegalArgumentException(
                    field + " excede o limite do contrato.");
        }
        List<String> result = new ArrayList<>(values.size());
        for (String value : values) {
            String text = requiredText(value, field);
            if (text.length() > 128) {
                throw new IllegalArgumentException(
                        field + " contém um valor longo.");
            }
            result.add(text);
        }
        return List.copyOf(result);
    }

    private String canonicalAmount(BigDecimal amount) {
        Objects.requireNonNull(amount, "amount");
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException(
                    "amount deve ser maior que zero.");
        }
        try {
            return amount.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException(
                    "amount excede a precisão monetária.",
                    exception);
        }
    }

    private String canonicalRiskScore(BigDecimal score) {
        Objects.requireNonNull(score, "riskScore");
        if (score.signum() < 0 || score.compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException(
                    "riskScore deve estar entre zero e um.");
        }
        return score.stripTrailingZeros().toPlainString();
    }

    private void validateOutcome(
            AuthorizationOutcome outcome,
            CardRiskAuthorizationOrchestrator.RiskDecision riskDecision,
            boolean requiresManualReview,
            String finalStage) {
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(riskDecision, "riskDecision");
        if (outcome == AuthorizationOutcome.MANUAL_REVIEW) {
            if (riskDecision != CardRiskAuthorizationOrchestrator.RiskDecision.REVIEW
                    || !requiresManualReview
                    || !"RISK_REVIEW".equals(finalStage)) {
                throw new IllegalArgumentException(
                        "A trilha de revisão manual está inconsistente.");
            }
            return;
        }
        if (requiresManualReview) {
            throw new IllegalArgumentException(
                    "A decisão não pode exigir revisão manual.");
        }
        if (outcome == AuthorizationOutcome.AUTHORIZED) {
            if (riskDecision != CardRiskAuthorizationOrchestrator.RiskDecision.APPROVE
                    || !"AUTHORIZED".equals(finalStage)) {
                throw new IllegalArgumentException(
                        "A trilha de autorização está inconsistente.");
            }
            return;
        }
        if ("AUTHORIZED".equals(finalStage)
                || "RISK_REVIEW".equals(finalStage)
                || riskDecision
                        == CardRiskAuthorizationOrchestrator.RiskDecision.REVIEW
                || (riskDecision
                                == CardRiskAuthorizationOrchestrator.RiskDecision.DECLINE
                        && !"RISK_DECLINED".equals(finalStage))
                || !List.of(
                                "RISK_DECLINED",
                                "LOCAL_DECLINED",
                                "NETWORK_DECLINED")
                        .contains(finalStage)) {
            throw new IllegalArgumentException(
                    "A trilha de recusa está inconsistente.");
        }
    }

    private String digest(Map<String, Object> event) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String field : scalarFields()) {
                updateText(digest, fieldValue(event, field));
            }
            for (String field : listFields()) {
                updateList(digest, listValue(event, field));
            }
            Object assessmentDigest = event.get("riskAssessmentDigest");
            if (assessmentDigest != null) {
                if (!(assessmentDigest instanceof String value)) {
                    throw new IllegalArgumentException(
                            "riskAssessmentDigest deve ser um texto.");
                }
                updateText(digest, "riskAssessmentDigest");
                updateText(digest, value);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "SHA-256 não está disponível.",
                    exception);
        }
    }

    private List<String> scalarFields() {
        return List.of(
                "schemaVersion",
                "eventType",
                "eventId",
                "transactionId",
                "occurredAt",
                "amount",
                "currency",
                "merchantCategory",
                "decision",
                "reason",
                "riskDecision",
                "riskScore",
                "requiresManualReview",
                "finalStage");
    }

    private List<String> listFields() {
        return List.of("stagePath", "riskFactors", "alertTypes");
    }

    private String fieldValue(Map<String, Object> event, String field) {
        Object value = event.get(field);
        if ("requiresManualReview".equals(field)) {
            return Boolean.TRUE.equals(value) ? "true" : "false";
        }
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(
                    "Campo do evento ausente: " + field);
        }
        return text;
    }

    private List<String> listValue(Map<String, Object> event, String field) {
        Object value = event.get(field);
        if (!(value instanceof List<?> values)) {
            throw new IllegalArgumentException(
                    "Lista do evento ausente: " + field);
        }
        List<String> result = new ArrayList<>(values.size());
        for (Object item : values) {
            if (!(item instanceof String text)) {
                throw new IllegalArgumentException(
                        "Lista do evento inválida: " + field);
            }
            result.add(text);
        }
        return result;
    }

    private void updateList(MessageDigest digest, List<String> values) {
        digest.update(ByteBuffer.allocate(Integer.BYTES)
                .putInt(values.size())
                .array());
        for (String value : values) {
            updateText(digest, value);
        }
    }

    private void updateText(MessageDigest digest, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES)
                .putInt(bytes.length)
                .array());
        digest.update(bytes);
    }

    private String requiredText(String value, String field) {
        if (value == null
                || value.isBlank()
                || value.length() > 256
                || !value.equals(value.trim())) {
            throw new IllegalArgumentException(
                    field + " deve ser um texto canônico.");
        }
        return value;
    }

    @FunctionalInterface
    public interface EventTransport {
        void publish(Map<String, Object> event);
    }
}

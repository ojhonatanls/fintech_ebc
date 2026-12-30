// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.boletos;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public record BoletoRiskAssessmentContract(
        String transactionId,
        BigDecimal amount,
        LocalDate dueDate,
        Decision decision,
        int score,
        String reason,
        List<String> factors,
        List<String> alertTypes,
        boolean requiresManualReview,
        long assessedAtEpochMillis,
        String assessmentDigest) {

    private static final String SCHEMA_VERSION = "1.0";
    private static final String PAYMENT_RAIL = "BOLETO";
    private static final Pattern DIGEST_PATTERN =
            Pattern.compile("[a-f0-9]{64}");
    private static final Set<String> FIELDS = Set.of(
            "schemaVersion",
            "paymentRail",
            "transactionId",
            "amount",
            "dueDate",
            "decision",
            "score",
            "reason",
            "factors",
            "alertTypes",
            "requiresManualReview",
            "assessedAtEpochMillis",
            "assessmentDigest");

    public BoletoRiskAssessmentContract {
        transactionId = requiredText(transactionId, "transactionId", 128);
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(dueDate, "dueDate");
        Objects.requireNonNull(decision, "decision");
        reason = requiredText(reason, "reason", 128);
        factors = immutableTextList(factors, "factors");
        alertTypes = immutableTextList(alertTypes, "alertTypes");
        assessmentDigest = requiredText(
                assessmentDigest,
                "assessmentDigest",
                64);
        if (amount.signum() <= 0
                || amount.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException(
                    "amount must be positive with at most two decimal places");
        }
        amount = amount.setScale(2);
        if (score < 0 || score > 1000) {
            throw new IllegalArgumentException(
                    "score must be between zero and one thousand");
        }
        if (requiresManualReview != (decision == Decision.REVIEW)) {
            throw new IllegalArgumentException(
                    "decision and manual review flag do not match");
        }
        if (decision == Decision.APPROVE
                && (score >= 300
                || !"CLEAR".equals(reason)
                || !alertTypes.isEmpty())) {
            throw new IllegalArgumentException(
                    "approved risk assessment has inconsistent signals");
        }
        if (decision == Decision.REVIEW
                && (!Set.of("FRAUD_REVIEW", "AML_ALERT").contains(reason)
                || score < 300
                || score >= 600
                || ("AML_ALERT".equals(reason) != !alertTypes.isEmpty()))) {
            throw new IllegalArgumentException(
                    "review assessment has inconsistent signals");
        }
        if (decision == Decision.DECLINE
                && (!Set.of("FRAUD_DECLINE", "RESTRICTED_PARTY").contains(reason)
                || score < 600
                || ("RESTRICTED_PARTY".equals(reason)
                        != alertTypes.contains("RESTRICTED_PARTY_MATCH")))) {
            throw new IllegalArgumentException(
                    "declined assessment has inconsistent signals");
        }
        if (assessedAtEpochMillis < 0
                || !DIGEST_PATTERN.matcher(assessmentDigest).matches()) {
            throw new IllegalArgumentException(
                    "assessment metadata is invalid");
        }
    }

    public static BoletoRiskAssessmentContract fromMap(
            Map<?, ?> payload,
            String expectedTransactionId,
            BigDecimal expectedAmount,
            LocalDate expectedDueDate) {
        Objects.requireNonNull(payload, "payload");
        String transactionId = text(
                payload.get("transactionId"),
                "transactionId",
                128);
        if (!payload.keySet().equals(FIELDS)
                || !SCHEMA_VERSION.equals(payload.get("schemaVersion"))
                || !PAYMENT_RAIL.equals(payload.get("paymentRail"))) {
            throw new IllegalArgumentException(
                    "boleto risk assessment has an unsupported contract");
        }
        if (!transactionId.equals(requiredText(
                expectedTransactionId,
                "expectedTransactionId",
                128))) {
            throw new IllegalArgumentException(
                    "risk assessment belongs to another transaction");
        }
        BigDecimal amount = decimal(payload.get("amount"), "amount");
        if (amount.compareTo(expectedAmount) != 0) {
            throw new IllegalArgumentException(
                    "risk assessment amount does not match the boleto");
        }
        LocalDate dueDate;
        try {
            Object value = payload.get("dueDate");
            if (!(value instanceof String text)) {
                throw new IllegalArgumentException(
                        "dueDate must be an ISO calendar date");
            }
            dueDate = LocalDate.parse(text);
            if (!dueDate.toString().equals(text)) {
                throw new IllegalArgumentException(
                        "dueDate must use canonical ISO format");
            }
        } catch (java.time.DateTimeException exception) {
            throw new IllegalArgumentException(
                    "dueDate must be an ISO calendar date",
                    exception);
        }
        if (!dueDate.equals(expectedDueDate)) {
            throw new IllegalArgumentException(
                    "risk assessment due date does not match the boleto");
        }
        Decision decision = parseDecision(payload.get("decision"));
        int score = integer(payload.get("score"), "score");
        String reason = text(payload.get("reason"), "reason", 128);
        List<String> factors = textList(payload.get("factors"), "factors");
        List<String> alertTypes = textList(
                payload.get("alertTypes"),
                "alertTypes");
        Object manualReviewValue = payload.get("requiresManualReview");
        if (!(manualReviewValue instanceof Boolean manualReview)) {
            throw new IllegalArgumentException(
                    "requiresManualReview must be boolean");
        }
        long assessedAt = longInteger(
                payload.get("assessedAtEpochMillis"),
                "assessedAtEpochMillis");
        String suppliedDigest = text(
                payload.get("assessmentDigest"),
                "assessmentDigest",
                64);
        BoletoRiskAssessmentContract contract =
                new BoletoRiskAssessmentContract(
                        transactionId,
                        amount,
                        dueDate,
                        decision,
                        score,
                        reason,
                        factors,
                        alertTypes,
                        manualReview,
                        assessedAt,
                        suppliedDigest);
        String expectedDigest = digest(contract);
        if (!MessageDigest.isEqual(
                suppliedDigest.getBytes(StandardCharsets.US_ASCII),
                expectedDigest.getBytes(StandardCharsets.US_ASCII))) {
            throw new IllegalArgumentException(
                    "assessmentDigest does not match the contract");
        }
        return contract;
    }

    public static String digest(BoletoRiskAssessmentContract contract) {
        Objects.requireNonNull(contract, "contract");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            List<String> scalarValues = List.of(
                    SCHEMA_VERSION,
                    PAYMENT_RAIL,
                    contract.transactionId(),
                    contract.amount().toPlainString(),
                    contract.dueDate().toString(),
                    contract.decision().name(),
                    Integer.toString(contract.score()),
                    contract.reason(),
                    contract.requiresManualReview() ? "true" : "false",
                    Long.toString(contract.assessedAtEpochMillis()));
            for (String value : scalarValues) {
                updateText(digest, value);
            }
            updateList(digest, contract.factors());
            updateList(digest, contract.alertTypes());
            return java.util.HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "SHA-256 is not available",
                    exception);
        }
    }

    private static void updateList(
            MessageDigest digest,
            List<String> values) {
        digest.update(ByteBuffer.allocate(Integer.BYTES)
                .putInt(values.size())
                .array());
        values.forEach(value -> updateText(digest, value));
    }

    private static void updateText(MessageDigest digest, String value) {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES)
                .putInt(encoded.length)
                .array());
        digest.update(encoded);
    }

    private static Decision parseDecision(Object value) {
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException("decision must be text");
        }
        try {
            return Decision.valueOf(text);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(
                    "decision is unsupported",
                    exception);
        }
    }

    private static BigDecimal decimal(Object value, String field) {
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(field + " must be a decimal string");
        }
        try {
            BigDecimal result = new BigDecimal(text);
            if (result.stripTrailingZeros().scale() > 2
                    || !result.setScale(2).toPlainString().equals(text)) {
                throw new IllegalArgumentException(
                        field + " must use canonical two-decimal format");
            }
            return result.setScale(2);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(
                    field + " must be a valid decimal",
                    exception);
        }
    }

    private static int integer(Object value, String field) {
        long result = longInteger(value, field);
        if (result < Integer.MIN_VALUE || result > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(field + " is outside integer range");
        }
        return (int) result;
    }

    private static long longInteger(Object value, String field) {
        if (!(value instanceof Number number)) {
            throw new IllegalArgumentException(field + " must be an integer");
        }
        try {
            if (number instanceof BigDecimal decimal) {
                return decimal.longValueExact();
            }
            if (number instanceof BigInteger integer) {
                return integer.longValueExact();
            }
            long result = number.longValue();
            if (number.doubleValue() != (double) result) {
                throw new ArithmeticException("not an exact integer");
            }
            return result;
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException(
                    field + " must be an exact integer",
                    exception);
        }
    }

    private static List<String> textList(Object value, String field) {
        if (!(value instanceof List<?> values) || values.size() > 64) {
            throw new IllegalArgumentException(field + " must be a bounded list");
        }
        List<String> result = new ArrayList<>();
        for (Object item : values) {
            result.add(text(item, field, 128));
        }
        if (result.size() != new HashSet<>(result).size()
                || !result.equals(result.stream().sorted().toList())) {
            throw new IllegalArgumentException(
                    field + " must be unique and sorted");
        }
        return List.copyOf(result);
    }

    private static List<String> immutableTextList(
            List<String> values,
            String field) {
        Objects.requireNonNull(values, field);
        if (values.size() > 64) {
            throw new IllegalArgumentException(field + " must be a bounded list");
        }
        List<String> result = new ArrayList<>();
        for (String value : values) {
            result.add(requiredText(value, field, 128));
        }
        if (result.size() != new HashSet<>(result).size()
                || !result.equals(result.stream().sorted().toList())) {
            throw new IllegalArgumentException(
                    field + " must be unique and sorted");
        }
        return List.copyOf(result);
    }

    private static String text(Object value, String field, int maximumLength) {
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(field + " must be text");
        }
        return requiredText(text, field, maximumLength);
    }

    private static String requiredText(
            String value,
            String field,
            int maximumLength) {
        if (value == null
                || value.isBlank()
                || !value.equals(value.trim())
                || value.length() > maximumLength) {
            throw new IllegalArgumentException(
                    field + " must be canonical non-empty text");
        }
        return value;
    }

    public enum Decision {
        APPROVE,
        REVIEW,
        DECLINE
    }
}

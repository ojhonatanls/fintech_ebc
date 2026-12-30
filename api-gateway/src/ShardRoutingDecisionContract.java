// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.gateway;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public record ShardRoutingDecisionContract(
        String tenantId,
        String shardId,
        long topologyGeneration,
        String decisionDigest) {

    private static final String SCHEMA_VERSION = "1.0";
    private static final Set<String> FIELDS = Set.of(
            "schemaVersion",
            "tenantId",
            "shardId",
            "topologyGeneration",
            "decisionDigest");

    public ShardRoutingDecisionContract {
        requireText(tenantId, "tenantId", 128);
        requireText(shardId, "shardId", 64);
        requireText(decisionDigest, "decisionDigest", 64);
        if (!shardId.matches("[A-Za-z0-9._-]+")) {
            throw new IllegalArgumentException("shardId has an invalid shape");
        }
        if (topologyGeneration < 0) {
            throw new IllegalArgumentException(
                    "topologyGeneration must be non-negative");
        }
        if (!decisionDigest.matches("[a-f0-9]{64}")) {
            throw new IllegalArgumentException("decisionDigest is invalid");
        }
    }

    public static ShardRoutingDecisionContract fromMap(
            Map<?, ?> payload,
            String expectedTenantId) {
        Objects.requireNonNull(payload, "payload");
        String normalizedTenant = requireText(
                expectedTenantId,
                "expectedTenantId",
                128);
        if (!payload.keySet().equals(FIELDS)) {
            throw new IllegalArgumentException(
                    "shard route response has an unsupported shape");
        }
        if (!SCHEMA_VERSION.equals(payload.get("schemaVersion"))) {
            throw new IllegalArgumentException(
                    "shard route response has an unsupported schemaVersion");
        }
        String tenantId = text(payload.get("tenantId"), "tenantId", 128);
        if (!normalizedTenant.equals(tenantId)) {
            throw new IllegalArgumentException(
                    "shard route response belongs to another tenant");
        }
        String shardId = text(payload.get("shardId"), "shardId", 64);
        long generation = generation(payload.get("topologyGeneration"));
        String suppliedDigest = text(
                payload.get("decisionDigest"),
                "decisionDigest",
                64);
        String expectedDigest = digest(tenantId, shardId, generation);
        if (!MessageDigest.isEqual(
                suppliedDigest.getBytes(StandardCharsets.US_ASCII),
                expectedDigest.getBytes(StandardCharsets.US_ASCII))) {
            throw new IllegalArgumentException(
                    "shard route response digest does not match");
        }
        return new ShardRoutingDecisionContract(
                tenantId,
                shardId,
                generation,
                suppliedDigest);
    }

    static String digest(String tenantId, String shardId, long generation) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            updateText(digest, SCHEMA_VERSION);
            updateText(digest, tenantId);
            updateText(digest, shardId);
            updateText(digest, Long.toString(generation));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "SHA-256 is not available",
                    exception);
        }
    }

    private static long generation(Object value) {
        if (!(value instanceof Number number)) {
            throw new IllegalArgumentException(
                    "topologyGeneration must be an integer");
        }
        try {
            if (number instanceof java.math.BigDecimal decimal) {
                return decimal.longValueExact();
            }
            if (number instanceof java.math.BigInteger integer) {
                return integer.longValueExact();
            }
            long result = number.longValue();
            if (number.doubleValue() != (double) result) {
                throw new ArithmeticException("not an exact integer");
            }
            return result;
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException(
                    "topologyGeneration must be an exact integer",
                    exception);
        }
    }

    private static void updateText(MessageDigest digest, String value) {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES)
                .putInt(encoded.length)
                .array());
        digest.update(encoded);
    }

    private static String text(Object value, String field, int maximumLength) {
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(field + " must be text");
        }
        return requireText(text, field, maximumLength);
    }

    private static String requireText(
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
}

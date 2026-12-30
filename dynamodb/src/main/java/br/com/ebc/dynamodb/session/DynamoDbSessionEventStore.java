// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.dynamodb.session;

import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public class DynamoDbSessionEventStore implements SessionEventStore {

    public static final String DEFAULT_TABLE_NAME = "ebc-sessions";
    public static final String SESSION_ID_ATTRIBUTE = "sessionId";
    public static final String EXPIRY_ATTRIBUTE = "expiresAtEpochSeconds";

    private static final String VERSION_ATTRIBUTE = "version";

    private final DynamoDbClient client;
    private final String tableName;

    public DynamoDbSessionEventStore(DynamoDbClient client, String tableName) {
        this.client = Objects.requireNonNull(client, "DynamoDB client is required");
        if (tableName == null || tableName.isBlank()) {
            throw new IllegalArgumentException("DynamoDB table name is required");
        }
        this.tableName = tableName;
    }

    @Override
    public ApplyResult apply(SessionLifecycleEvent event) {
        Objects.requireNonNull(event, "Session event is required");
        Map<String, AttributeValue> item = toItem(event);
        try {
            client.putItem(PutItemRequest.builder()
                    .tableName(tableName)
                    .item(item)
                    .conditionExpression("attribute_not_exists(#version) OR #version < :incoming")
                    .expressionAttributeNames(Map.of("#version", VERSION_ATTRIBUTE))
                    .expressionAttributeValues(Map.of(
                            ":incoming", number(Long.toString(event.version()))))
                    .build());
            return ApplyResult.APPLIED;
        } catch (ConditionalCheckFailedException staleEvent) {
            Optional<StoredSession> current = loadSession(event.sessionId());
            if (current.isEmpty()) {
                throw staleEvent;
            }
            StoredSession stored = current.get();
            SessionSnapshot snapshot = stored.snapshot();
            if (event.version() < snapshot.version()) {
                return ApplyResult.STALE;
            }
            if (isExactReplay(event, snapshot, stored.preciseTimestamps())) {
                return ApplyResult.DUPLICATE;
            }
            throw new IllegalStateException("EBC_SES_VERSION_CONFLICT", staleEvent);
        }
    }

    public Optional<SessionSnapshot> findBySessionId(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("sessionId is required");
        }
        return loadSession(sessionId).map(StoredSession::snapshot);
    }

    private Optional<StoredSession> loadSession(String sessionId) {
        GetItemResponse response = client.getItem(GetItemRequest.builder()
                .tableName(tableName)
                .consistentRead(true)
                .key(Map.of(SESSION_ID_ATTRIBUTE, text(sessionId)))
                .build());
        Map<String, AttributeValue> item = response.item();
        if (item == null || item.isEmpty()) {
            return Optional.empty();
        }
        boolean hasOccurredPrecision = item.containsKey("occurredAtPrecision");
        boolean hasExpiryPrecision = item.containsKey("expiresAtPrecision");
        if (hasOccurredPrecision != hasExpiryPrecision) {
            throw new IllegalStateException("DynamoDB session timestamp precision is incomplete");
        }
        SessionSnapshot snapshot = new SessionSnapshot(
                string(item, SESSION_ID_ATTRIBUTE),
                string(item, "principalId"),
                SessionAction.valueOf(string(item, "state")),
                number(item, VERSION_ATTRIBUTE),
                string(item, "lastEventId"),
                instant(item, "occurredAtPrecision", "occurredAtEpochSeconds"),
                instant(item, "expiresAtPrecision", EXPIRY_ATTRIBUTE));
        return Optional.of(new StoredSession(
                snapshot,
                hasOccurredPrecision));
    }

    private Map<String, AttributeValue> toItem(SessionLifecycleEvent event) {
        Map<String, AttributeValue> item = new HashMap<>();
        item.put(SESSION_ID_ATTRIBUTE, text(event.sessionId()));
        item.put("principalId", text(event.principalId()));
        item.put("state", text(event.action().name()));
        item.put(VERSION_ATTRIBUTE, number(Long.toString(event.version())));
        item.put("lastEventId", text(event.eventId()));
        item.put("occurredAtEpochSeconds",
                number(Long.toString(event.occurredAt().getEpochSecond())));
        item.put("occurredAtPrecision", text(event.occurredAt().toString()));
        item.put(EXPIRY_ATTRIBUTE,
                number(Long.toString(event.effectiveExpiry().getEpochSecond())));
        item.put("expiresAtPrecision", text(event.effectiveExpiry().toString()));
        return item;
    }

    private boolean isExactReplay(
            SessionLifecycleEvent event,
            SessionSnapshot snapshot,
            boolean preciseTimestamps) {
        return event.version() == snapshot.version()
                && event.eventId().equals(snapshot.lastEventId())
                && event.principalId().equals(snapshot.principalId())
                && event.action() == snapshot.state()
                && (preciseTimestamps
                        ? event.occurredAt().equals(snapshot.occurredAt())
                                && event.effectiveExpiry().equals(snapshot.expiresAt())
                        : event.occurredAt().getEpochSecond()
                                == snapshot.occurredAt().getEpochSecond()
                                && event.effectiveExpiry().getEpochSecond()
                                        == snapshot.expiresAt().getEpochSecond());
    }

    private Instant instant(
            Map<String, AttributeValue> item,
            String precisionAttribute,
            String epochAttribute) {
        if (item.containsKey(precisionAttribute) && item.get(precisionAttribute) == null) {
            throw new IllegalStateException(
                    "DynamoDB session item has an invalid " + precisionAttribute);
        }
        AttributeValue precise = item.get(precisionAttribute);
        if (precise == null) {
            return Instant.ofEpochSecond(number(item, epochAttribute));
        }
        if (precise.s() == null) {
            throw new IllegalStateException(
                    "DynamoDB session item has an invalid " + precisionAttribute);
        }
        try {
            return Instant.parse(precise.s());
        } catch (DateTimeParseException invalidTimestamp) {
            throw new IllegalStateException(
                    "DynamoDB session item has an invalid " + precisionAttribute,
                    invalidTimestamp);
        }
    }

    private AttributeValue text(String value) {
        return AttributeValue.builder().s(value).build();
    }

    private AttributeValue number(String value) {
        return AttributeValue.builder().n(value).build();
    }

    private String string(Map<String, AttributeValue> item, String name) {
        AttributeValue value = item.get(name);
        if (value == null || value.s() == null) {
            throw new IllegalStateException("DynamoDB session item is missing " + name);
        }
        return value.s();
    }

    private long number(Map<String, AttributeValue> item, String name) {
        AttributeValue value = item.get(name);
        if (value == null || value.n() == null) {
            throw new IllegalStateException("DynamoDB session item is missing " + name);
        }
        return Long.parseLong(value.n());
    }

    private record StoredSession(SessionSnapshot snapshot, boolean preciseTimestamps) {
    }
}

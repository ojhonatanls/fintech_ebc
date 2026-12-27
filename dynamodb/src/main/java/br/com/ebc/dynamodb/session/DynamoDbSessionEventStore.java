package br.com.ebc.dynamodb.session;

import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;

import java.time.Instant;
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
            Optional<SessionSnapshot> current = findBySessionId(event.sessionId());
            if (current.isEmpty()) {
                throw staleEvent;
            }
            SessionSnapshot snapshot = current.get();
            if (event.version() < snapshot.version()) {
                return ApplyResult.STALE;
            }
            if (isExactReplay(event, snapshot)) {
                return ApplyResult.DUPLICATE;
            }
            throw new IllegalStateException("EBC_SES_VERSION_CONFLICT", staleEvent);
        }
    }

    public Optional<SessionSnapshot> findBySessionId(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("sessionId is required");
        }
        GetItemResponse response = client.getItem(GetItemRequest.builder()
                .tableName(tableName)
                .consistentRead(true)
                .key(Map.of(SESSION_ID_ATTRIBUTE, text(sessionId)))
                .build());
        Map<String, AttributeValue> item = response.item();
        if (item == null || item.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new SessionSnapshot(
                string(item, SESSION_ID_ATTRIBUTE),
                string(item, "principalId"),
                SessionAction.valueOf(string(item, "state")),
                number(item, VERSION_ATTRIBUTE),
                string(item, "lastEventId"),
                Instant.ofEpochSecond(number(item, "occurredAtEpochSeconds")),
                Instant.ofEpochSecond(number(item, EXPIRY_ATTRIBUTE))));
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
        item.put(EXPIRY_ATTRIBUTE,
                number(Long.toString(event.effectiveExpiry().getEpochSecond())));
        return item;
    }

    private boolean isExactReplay(SessionLifecycleEvent event, SessionSnapshot snapshot) {
        return event.version() == snapshot.version()
                && event.eventId().equals(snapshot.lastEventId())
                && event.principalId().equals(snapshot.principalId())
                && event.action() == snapshot.state()
                && event.occurredAt().getEpochSecond()
                        == snapshot.occurredAt().getEpochSecond()
                && event.effectiveExpiry().getEpochSecond()
                        == snapshot.expiresAt().getEpochSecond();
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
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.kafka.session;

import br.com.ebc.dynamodb.session.DynamoDbSessionEventStore;
import br.com.ebc.dynamodb.session.SessionAction;
import br.com.ebc.dynamodb.session.SessionEventStore;
import br.com.ebc.dynamodb.session.SessionLifecycleEvent;
import br.com.ebc.dynamodb.session.SessionSnapshot;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DynamoDbSessionEventStoreTest {

    private static final Instant STARTED_AT = Instant.parse("2026-12-07T10:00:00Z");
    private final DynamoDbClient client = mock(DynamoDbClient.class);
    private final DynamoDbSessionEventStore store =
            new DynamoDbSessionEventStore(client, "ebc-sessions");

    @Test
    void writesSessionStateWithVersionGuardAndTtl() {
        SessionLifecycleEvent event = event(
                SessionAction.STARTED, 1, Instant.parse("2026-12-08T10:00:00Z"));

        assertEquals(SessionEventStore.ApplyResult.APPLIED, store.apply(event));

        ArgumentCaptor<PutItemRequest> request = ArgumentCaptor.forClass(PutItemRequest.class);
        verify(client).putItem(request.capture());
        PutItemRequest write = request.getValue();
        assertEquals("ebc-sessions", write.tableName());
        assertEquals(
                "attribute_not_exists(#version) OR #version < :incoming",
                write.conditionExpression());
        assertEquals("session-22", write.item().get("sessionId").s());
        assertEquals("principal-33", write.item().get("principalId").s());
        assertEquals("STARTED", write.item().get("state").s());
        assertEquals("1", write.item().get("version").n());
        assertEquals("evt-11", write.item().get("lastEventId").s());
        assertEquals("1796724000", write.item().get("expiresAtEpochSeconds").n());
        assertEquals(STARTED_AT.toString(), write.item().get("occurredAtPrecision").s());
        assertEquals(
                "2026-12-08T10:00:00Z",
                write.item().get("expiresAtPrecision").s());
        assertEquals("1", write.expressionAttributeValues().get(":incoming").n());
    }

    @Test
    void revokedSessionExpiresAtRevocationTime() {
        SessionLifecycleEvent event = event(SessionAction.REVOKED, 2, null);

        store.apply(event);

        ArgumentCaptor<PutItemRequest> request = ArgumentCaptor.forClass(PutItemRequest.class);
        verify(client).putItem(request.capture());
        assertEquals("REVOKED", request.getValue().item().get("state").s());
        assertEquals(
                Long.toString(STARTED_AT.getEpochSecond()),
                request.getValue().item().get("expiresAtEpochSeconds").n());
    }

    @Test
    void classifiesOlderVersionsAsStale() {
        when(client.putItem(any(PutItemRequest.class))).thenThrow(
                ConditionalCheckFailedException.builder().message("stale version").build());
        when(client.getItem(any(GetItemRequest.class))).thenReturn(
                GetItemResponse.builder().item(storedItem(
                        2,
                        SessionAction.RENEWED,
                        "evt-22",
                        STARTED_AT.plusSeconds(60),
                        STARTED_AT.plusSeconds(3600))).build());

        assertEquals(
                SessionEventStore.ApplyResult.STALE,
                store.apply(event(SessionAction.RENEWED, 1,
                        Instant.parse("2026-12-09T10:00:00Z"))));
        verify(client).putItem(any(PutItemRequest.class));
    }

    @Test
    void recognizesAnExactVersionReplay() {
        when(client.putItem(any(PutItemRequest.class))).thenThrow(
                ConditionalCheckFailedException.builder().message("stale version").build());
        when(client.getItem(any(GetItemRequest.class))).thenReturn(
                GetItemResponse.builder().item(storedItem(
                        1,
                        SessionAction.RENEWED,
                        "evt-11",
                        STARTED_AT,
                        STARTED_AT.plusSeconds(86_400))).build());
        SessionLifecycleEvent replay = new SessionLifecycleEvent(
                "evt-11",
                "session-22",
                "principal-33",
                SessionAction.RENEWED,
                1,
                STARTED_AT.plusNanos(400_000),
                STARTED_AT.plusSeconds(86_400).plusNanos(400_000));

        assertEquals(
                SessionEventStore.ApplyResult.DUPLICATE,
                store.apply(replay));
        ArgumentCaptor<GetItemRequest> request = ArgumentCaptor.forClass(GetItemRequest.class);
        verify(client).getItem(request.capture());
        assertTrue(request.getValue().consistentRead());
    }

    @Test
    void rejectsConflictingPayloadsAtTheSameVersion() {
        when(client.putItem(any(PutItemRequest.class))).thenThrow(
                ConditionalCheckFailedException.builder().message("stale version").build());
        when(client.getItem(any(GetItemRequest.class))).thenReturn(
                GetItemResponse.builder().item(storedItem(
                        1,
                        SessionAction.RENEWED,
                        "evt-11",
                        STARTED_AT,
                        STARTED_AT.plusSeconds(86_400))).build());

        IllegalStateException conflict = assertThrows(
                IllegalStateException.class,
                () -> store.apply(event(
                        SessionAction.STARTED,
                        1,
                        STARTED_AT.plusSeconds(86_400))));

        assertEquals("EBC_SES_VERSION_CONFLICT", conflict.getMessage());
    }

    @Test
    void rejectsSameVersionReplayWithDifferentSubsecondTimestamps() {
        Map<String, AttributeValue> item = new HashMap<>(storedItem(
                1,
                SessionAction.STARTED,
                "evt-11",
                STARTED_AT,
                STARTED_AT.plusSeconds(86_400)));
        item.put("occurredAtPrecision", text(STARTED_AT.toString()));
        item.put(
                "expiresAtPrecision",
                text(STARTED_AT.plusSeconds(86_400).toString()));
        when(client.putItem(any(PutItemRequest.class))).thenThrow(
                ConditionalCheckFailedException.builder().message("stale version").build());
        when(client.getItem(any(GetItemRequest.class)))
                .thenReturn(GetItemResponse.builder().item(item).build());

        IllegalStateException conflict = assertThrows(
                IllegalStateException.class,
                () -> store.apply(new SessionLifecycleEvent(
                        "evt-11",
                        "session-22",
                        "principal-33",
                        SessionAction.STARTED,
                        1,
                        STARTED_AT.plusNanos(500_000_000),
                        STARTED_AT.plusSeconds(86_400).plusNanos(500_000_000))));

        assertEquals("EBC_SES_VERSION_CONFLICT", conflict.getMessage());
    }

    @Test
    void recognizesExactSubsecondReplayFromPrecisionAwareRows() {
        Instant occurredAt = STARTED_AT.plusNanos(500_000_000);
        Instant expiresAt = STARTED_AT.plusSeconds(86_400).plusNanos(500_000_000);
        Map<String, AttributeValue> item = new HashMap<>(storedItem(
                1,
                SessionAction.STARTED,
                "evt-11",
                occurredAt,
                expiresAt));
        item.put("occurredAtPrecision", text(occurredAt.toString()));
        item.put("expiresAtPrecision", text(expiresAt.toString()));
        when(client.putItem(any(PutItemRequest.class))).thenThrow(
                ConditionalCheckFailedException.builder().message("stale version").build());
        when(client.getItem(any(GetItemRequest.class)))
                .thenReturn(GetItemResponse.builder().item(item).build());

        SessionEventStore.ApplyResult result = store.apply(new SessionLifecycleEvent(
                "evt-11",
                "session-22",
                "principal-33",
                SessionAction.STARTED,
                1,
                occurredAt,
                expiresAt));

        assertEquals(SessionEventStore.ApplyResult.DUPLICATE, result);
    }

    @Test
    void propagatesDynamoDbFailuresOtherThanStaleVersion() {
        when(client.putItem(any(PutItemRequest.class))).thenThrow(
                DynamoDbException.builder().message("table unavailable").build());

        assertThrows(DynamoDbException.class,
                () -> store.apply(event(SessionAction.STARTED, 1,
                        Instant.parse("2026-12-08T10:00:00Z"))));
    }

    @Test
    void readsAConsistentSnapshotAndReturnsEmptyForUnknownSessions() {
        Map<String, AttributeValue> item = Map.of(
                "sessionId", text("session-22"),
                "principalId", text("principal-33"),
                "state", text("RENEWED"),
                "version", number("4"),
                "lastEventId", text("evt-44"),
                "occurredAtEpochSeconds", number("1796637600"),
                "expiresAtEpochSeconds", number("1796724000"));
        when(client.getItem(any(GetItemRequest.class)))
                .thenReturn(GetItemResponse.builder().item(item).build())
                .thenReturn(GetItemResponse.builder().item(Map.of()).build());

        Optional<SessionSnapshot> found = store.findBySessionId("session-22");
        Optional<SessionSnapshot> missing = store.findBySessionId("unknown");

        assertTrue(found.isPresent());
        assertAll(
                () -> assertEquals("session-22", found.get().sessionId()),
                () -> assertEquals("principal-33", found.get().principalId()),
                () -> assertEquals(SessionAction.RENEWED, found.get().state()),
                () -> assertEquals(4, found.get().version()),
                () -> assertEquals("evt-44", found.get().lastEventId()),
                () -> assertEquals(STARTED_AT, found.get().occurredAt()),
                () -> assertEquals(
                        Instant.parse("2026-12-08T10:00:00Z"), found.get().expiresAt()),
                () -> assertTrue(missing.isEmpty()));
        ArgumentCaptor<GetItemRequest> request = ArgumentCaptor.forClass(GetItemRequest.class);
        verify(client, org.mockito.Mockito.times(2)).getItem(request.capture());
        assertEquals("session-22", request.getAllValues().get(0).key().get("sessionId").s());
        assertTrue(request.getAllValues().get(0).consistentRead());
    }

    @Test
    void rejectsInvalidKeysAndReportsMalformedStoredRows() {
        assertThrows(IllegalArgumentException.class, () -> store.findBySessionId(" "));
        when(client.getItem(any(GetItemRequest.class)))
                .thenReturn(GetItemResponse.builder()
                        .item(Map.of("sessionId", text("session-22")))
                        .build());

        assertThrows(IllegalStateException.class, () -> store.findBySessionId("session-22"));

        Map<String, AttributeValue> partialPrecision = new HashMap<>(storedItem(
                1,
                SessionAction.STARTED,
                "evt-11",
                STARTED_AT,
                STARTED_AT.plusSeconds(86_400)));
        partialPrecision.put("occurredAtPrecision", text(STARTED_AT.toString()));
        when(client.getItem(any(GetItemRequest.class)))
                .thenReturn(GetItemResponse.builder().item(partialPrecision).build());

        assertThrows(IllegalStateException.class, () -> store.findBySessionId("session-22"));
    }

    @Test
    void constructorRequiresClientAndTableName() {
        assertThrows(NullPointerException.class,
                () -> new DynamoDbSessionEventStore(null, "ebc-sessions"));
        assertThrows(IllegalArgumentException.class,
                () -> new DynamoDbSessionEventStore(client, " "));
        verify(client, never()).putItem(any(PutItemRequest.class));
    }

    private SessionLifecycleEvent event(SessionAction action, long version, Instant expiresAt) {
        return new SessionLifecycleEvent(
                "evt-11",
                "session-22",
                "principal-33",
                action,
                version,
                STARTED_AT,
                expiresAt);
    }

    private Map<String, AttributeValue> storedItem(
            long version,
            SessionAction action,
            String eventId,
            Instant occurredAt,
            Instant expiresAt) {
        return Map.of(
                "sessionId", text("session-22"),
                "principalId", text("principal-33"),
                "state", text(action.name()),
                "version", number(Long.toString(version)),
                "lastEventId", text(eventId),
                "occurredAtEpochSeconds", number(Long.toString(occurredAt.getEpochSecond())),
                "expiresAtEpochSeconds", number(Long.toString(expiresAt.getEpochSecond())));
    }

    private static AttributeValue text(String value) {
        return AttributeValue.builder().s(value).build();
    }

    private static AttributeValue number(String value) {
        return AttributeValue.builder().n(value).build();
    }
}

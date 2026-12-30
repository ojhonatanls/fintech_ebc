// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.kafka.session;

import br.com.ebc.dynamodb.session.SessionAction;
import br.com.ebc.dynamodb.session.SessionEventStore;
import br.com.ebc.dynamodb.session.SessionLifecycleEvent;
import br.com.ebc.observability.TransactionMetricsAggregator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SessionEventProcessorTest {

    private final SessionEventStore store = mock(SessionEventStore.class);
    private final ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new JavaTimeModule());
    private final SessionEventProcessor processor =
            new SessionEventProcessor(objectMapper, store);

    @Test
    void decodesSessionEventAndDelegatesToPersistentStore() {
        String payload = """
                {
                  "eventId": "evt-11",
                  "sessionId": "session-22",
                  "principalId": "principal-33",
                  "action": "STARTED",
                  "version": 1,
                  "occurredAt": "2026-12-07T10:00:00Z",
                  "expiresAt": "2026-12-08T10:00:00Z"
                }
                """;
        when(store.apply(new SessionLifecycleEvent(
                "evt-11",
                "session-22",
                "principal-33",
                SessionAction.STARTED,
                1,
                Instant.parse("2026-12-07T10:00:00Z"),
                Instant.parse("2026-12-08T10:00:00Z"))))
                .thenReturn(SessionEventStore.ApplyResult.APPLIED);

        assertEquals(SessionEventStore.ApplyResult.APPLIED, processor.process(payload));
        verify(store).apply(new SessionLifecycleEvent(
                "evt-11",
                "session-22",
                "principal-33",
                SessionAction.STARTED,
                1,
                Instant.parse("2026-12-07T10:00:00Z"),
                Instant.parse("2026-12-08T10:00:00Z")));
    }

    @Test
    void malformedPayloadIsRejectedWithoutWritingToDynamoDb() {
        assertThrows(IllegalArgumentException.class,
                () -> processor.process("{\"sessionId\":"));
        assertThrows(IllegalArgumentException.class,
                () -> processor.process(" "));
        verifyNoInteractions(store);
    }

    @Test
    void invalidLifecycleFieldsDoNotReachTheStore() {
        String payload = """
                {
                  "eventId": "",
                  "sessionId": "session-22",
                  "principalId": "principal-33",
                  "action": "STARTED",
                  "version": 1,
                  "occurredAt": "2026-12-07T10:00:00Z",
                  "expiresAt": "2026-12-08T10:00:00Z"
                }
                """;

        assertThrows(IllegalArgumentException.class, () -> processor.process(payload));
        verifyNoInteractions(store);
    }

    @Test
    void recordsAppliedDuplicateAndStaleOutcomesInTheMetricsWindow() {
        TransactionMetricsAggregator metrics =
                new TransactionMetricsAggregator(java.time.Duration.ofMinutes(1));
        SessionEventProcessor measured = new SessionEventProcessor(objectMapper, store, metrics);
        String payload = """
                {
                  "eventId": "evt-11",
                  "sessionId": "session-22",
                  "principalId": "principal-33",
                  "action": "STARTED",
                  "version": 1,
                  "occurredAt": "2026-12-07T10:00:00Z",
                  "expiresAt": "2026-12-08T10:00:00Z"
                }
                """;
        when(store.apply(org.mockito.ArgumentMatchers.any(SessionLifecycleEvent.class)))
                .thenReturn(
                        SessionEventStore.ApplyResult.APPLIED,
                        SessionEventStore.ApplyResult.DUPLICATE,
                        SessionEventStore.ApplyResult.STALE);

        measured.process(payload);
        measured.process(payload);
        measured.process(payload);
        var snapshot = measured.metricsSnapshot(Instant.now().plusSeconds(1));

        assertAll(
                () -> assertEquals(1, snapshot.sessionEventAppliedCount()),
                () -> assertEquals(1, snapshot.sessionEventDuplicateCount()),
                () -> assertEquals(1, snapshot.sessionEventStaleCount()));
    }

    @Test
    void recordsVersionConflictsWithoutAcknowledgingTheEvent() {
        TransactionMetricsAggregator metrics =
                new TransactionMetricsAggregator(java.time.Duration.ofMinutes(1));
        SessionEventProcessor measured = new SessionEventProcessor(
                objectMapper, store, metrics);
        when(store.apply(org.mockito.ArgumentMatchers.any(SessionLifecycleEvent.class)))
                .thenThrow(new IllegalStateException("EBC_SES_VERSION_CONFLICT"));

        assertThrows(
                IllegalStateException.class,
                () -> measured.process("""
                        {
                          "eventId": "evt-conflict",
                          "sessionId": "session-22",
                          "principalId": "principal-33",
                          "action": "STARTED",
                          "version": 1,
                          "occurredAt": "2026-12-07T10:00:00Z",
                          "expiresAt": "2026-12-08T10:00:00Z"
                        }
                        """));

        var snapshot = measured.metricsSnapshot(Instant.now().plusSeconds(1));
        assertAll(
                () -> assertEquals(1, snapshot.sessionEventConflictCount()),
                () -> assertEquals(0, snapshot.sessionEventAppliedCount()),
                () -> assertEquals(0, snapshot.sessionEventDuplicateCount()));
    }

    @Test
    void doesNotClassifyTransientDynamoFailuresAsVersionConflicts() {
        TransactionMetricsAggregator metrics =
                new TransactionMetricsAggregator(java.time.Duration.ofMinutes(1));
        SessionEventProcessor measured = new SessionEventProcessor(
                objectMapper, store, metrics);
        when(store.apply(org.mockito.ArgumentMatchers.any(SessionLifecycleEvent.class)))
                .thenThrow(DynamoDbException.builder().message("table unavailable").build());

        assertThrows(DynamoDbException.class, () -> measured.process("""
                {
                  "eventId": "evt-retry",
                  "sessionId": "session-22",
                  "principalId": "principal-33",
                  "action": "STARTED",
                  "version": 1,
                  "occurredAt": "2026-12-07T10:00:00Z",
                  "expiresAt": "2026-12-08T10:00:00Z"
                }
                """));

        var snapshot = measured.metricsSnapshot(Instant.now().plusSeconds(1));
        assertAll(
                () -> assertEquals(0, snapshot.sessionEventConflictCount()),
                () -> assertEquals(0, snapshot.sessionEventAppliedCount()));
    }

    @Test
    void acceptsLegacyRevocationPayloadWithAdditionalAndNullFields() {
        String payload = """
                {
                  "eventId": "evt-12",
                  "sessionId": "session-22",
                  "principalId": "principal-33",
                  "action": "REVOKED",
                  "version": 2,
                  "occurredAt": "2026-12-07T10:00:00Z",
                  "expiresAt": null,
                  "issuer": null,
                  "legacyReason": "user logout"
                }
                """;
        when(store.apply(org.mockito.ArgumentMatchers.any(SessionLifecycleEvent.class)))
                .thenReturn(SessionEventStore.ApplyResult.APPLIED);

        assertEquals(SessionEventStore.ApplyResult.APPLIED, processor.process(payload));
    }
}

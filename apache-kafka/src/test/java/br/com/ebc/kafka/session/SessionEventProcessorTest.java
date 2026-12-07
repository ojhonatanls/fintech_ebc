package br.com.ebc.kafka.session;

import br.com.ebc.dynamodb.session.SessionAction;
import br.com.ebc.dynamodb.session.SessionEventStore;
import br.com.ebc.dynamodb.session.SessionLifecycleEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
}

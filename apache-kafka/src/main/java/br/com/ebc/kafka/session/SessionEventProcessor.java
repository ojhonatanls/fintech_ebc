package br.com.ebc.kafka.session;

import br.com.ebc.dynamodb.session.SessionEventStore;
import br.com.ebc.dynamodb.session.SessionLifecycleEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Objects;

public class SessionEventProcessor {

    private final ObjectMapper objectMapper;
    private final SessionEventStore sessionEventStore;

    public SessionEventProcessor(ObjectMapper objectMapper, SessionEventStore sessionEventStore) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "Object mapper is required");
        this.sessionEventStore = Objects.requireNonNull(
                sessionEventStore, "Session event store is required");
    }

    public SessionEventStore.ApplyResult process(String payload) {
        if (payload == null || payload.isBlank()) {
            throw new IllegalArgumentException("Session event payload is required");
        }
        try {
            SessionLifecycleEvent event = objectMapper.readValue(
                    payload, SessionLifecycleEvent.class);
            return sessionEventStore.apply(event);
        } catch (JsonProcessingException invalidPayload) {
            throw new IllegalArgumentException("Invalid session event payload", invalidPayload);
        }
    }
}

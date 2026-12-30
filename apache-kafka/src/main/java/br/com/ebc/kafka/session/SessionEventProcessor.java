// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.kafka.session;

import br.com.ebc.dynamodb.session.SessionEventStore;
import br.com.ebc.dynamodb.session.SessionLifecycleEvent;
import br.com.ebc.observability.TransactionMetricsAggregator;
import br.com.ebc.observability.TransactionMetricsSnapshot;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

public class SessionEventProcessor {

    private final ObjectMapper objectMapper;
    private final SessionEventStore sessionEventStore;
    private final TransactionMetricsAggregator metricsAggregator;

    public SessionEventProcessor(ObjectMapper objectMapper, SessionEventStore sessionEventStore) {
        this(objectMapper, sessionEventStore,
                new TransactionMetricsAggregator(Duration.ofMinutes(5)));
    }

    public SessionEventProcessor(
            ObjectMapper objectMapper,
            SessionEventStore sessionEventStore,
            TransactionMetricsAggregator metricsAggregator) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "Object mapper is required");
        this.sessionEventStore = Objects.requireNonNull(
                sessionEventStore, "Session event store is required");
        this.metricsAggregator = Objects.requireNonNull(
                metricsAggregator, "Session metrics aggregator is required");
    }

    public SessionEventStore.ApplyResult process(String payload) {
        if (payload == null || payload.isBlank()) {
            throw new IllegalArgumentException("Session event payload is required");
        }
        try {
            SessionLifecycleEvent event = objectMapper.readerFor(SessionLifecycleEvent.class)
                    .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(payload);
            SessionEventStore.ApplyResult result;
            try {
                result = sessionEventStore.apply(event);
            } catch (IllegalStateException conflict) {
                if ("EBC_SES_VERSION_CONFLICT".equals(conflict.getMessage())) {
                    metricsAggregator.recordSessionEventOutcome(
                            TransactionMetricsAggregator.SessionEventOutcome.CONFLICT,
                            Instant.now().truncatedTo(ChronoUnit.SECONDS));
                }
                throw conflict;
            }
            metricsAggregator.recordSessionEventOutcome(
                    TransactionMetricsAggregator.SessionEventOutcome.valueOf(result.name()),
                    Instant.now().truncatedTo(ChronoUnit.SECONDS));
            return result;
        } catch (JsonProcessingException invalidPayload) {
            throw new IllegalArgumentException("Invalid session event payload", invalidPayload);
        }
    }

    public TransactionMetricsSnapshot metricsSnapshot(Instant asOf) {
        return metricsAggregator.snapshot(asOf);
    }

    public void recordBatchCommitFailure(Instant occurredAt) {
        metricsAggregator.recordSessionBatchCommitFailure(occurredAt);
    }
}

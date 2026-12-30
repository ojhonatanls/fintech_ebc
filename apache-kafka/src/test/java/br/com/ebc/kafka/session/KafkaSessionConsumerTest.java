// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.kafka.session;

import br.com.ebc.dynamodb.session.SessionEventStore;
import br.com.ebc.dynamodb.session.SessionLifecycleEvent;
import br.com.ebc.observability.TransactionMetricsAggregator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;

class KafkaSessionConsumerTest {

    private static final Duration TIMEOUT = Duration.ofMillis(250);

    @Test
    void persistsEveryRecordBeforeCommittingTheBatch() {
        Consumer<String, String> consumer = mock(Consumer.class);
        SessionEventProcessor processor = mock(SessionEventProcessor.class);
        ConsumerRecords<String, String> records = records(List.of(
                new ConsumerRecord<>("sessions", 0, 0L, "session-1", "payload-1"),
                new ConsumerRecord<>("sessions", 0, 1L, "session-2", "payload-2")));
        when(consumer.poll(TIMEOUT)).thenReturn(records);
        when(processor.process("payload-1"))
                .thenReturn(SessionEventStore.ApplyResult.APPLIED);
        when(processor.process("payload-2"))
                .thenReturn(SessionEventStore.ApplyResult.APPLIED);
        KafkaSessionConsumer worker = new KafkaSessionConsumer(consumer, processor, TIMEOUT);

        assertEquals(2, worker.pollAndApply());

        InOrder order = inOrder(processor, consumer);
        order.verify(processor).process("payload-1");
        order.verify(processor).process("payload-2");
        order.verify(consumer).commitSync();
    }

    @Test
    void doesNotCommitOffsetsWhenAnyRecordFails() {
        Consumer<String, String> consumer = mock(Consumer.class);
        SessionEventProcessor processor = mock(SessionEventProcessor.class);
        when(consumer.poll(TIMEOUT)).thenReturn(records(List.of(
                new ConsumerRecord<>("sessions", 0, 0L, "session-1", "payload-1"),
                new ConsumerRecord<>("sessions", 0, 1L, "session-2", "payload-2"))));
        when(processor.process("payload-1"))
                .thenReturn(SessionEventStore.ApplyResult.APPLIED);
        when(processor.process("payload-2"))
                .thenThrow(new IllegalArgumentException("Invalid event"));
        KafkaSessionConsumer worker = new KafkaSessionConsumer(consumer, processor, TIMEOUT);

        assertThrows(IllegalArgumentException.class, worker::pollAndApply);

        verify(processor).process("payload-1");
        verify(processor).process("payload-2");
        verify(consumer, never()).commitSync();
    }

    @Test
    void skipsCommitForEmptyPollAndReturnsZeroRecords() {
        Consumer<String, String> consumer = mock(Consumer.class);
        SessionEventProcessor processor = mock(SessionEventProcessor.class);
        when(consumer.poll(TIMEOUT)).thenReturn(new ConsumerRecords<>(Map.of()));
        KafkaSessionConsumer worker = new KafkaSessionConsumer(consumer, processor, TIMEOUT);

        assertEquals(0, worker.pollAndApply());
        verify(consumer, never()).commitSync();
    }

    @Test
    void reportsOutcomesForTheCurrentBatch() {
        Consumer<String, String> consumer = mock(Consumer.class);
        SessionEventProcessor processor = mock(SessionEventProcessor.class);
        when(consumer.poll(TIMEOUT)).thenReturn(records(List.of(
                new ConsumerRecord<>("sessions", 0, 0L, "session-1", "applied"),
                new ConsumerRecord<>("sessions", 0, 1L, "session-2", "duplicate"),
                new ConsumerRecord<>("sessions", 0, 2L, "session-3", "stale"))));
        when(processor.process("applied")).thenReturn(SessionEventStore.ApplyResult.APPLIED);
        when(processor.process("duplicate")).thenReturn(SessionEventStore.ApplyResult.DUPLICATE);
        when(processor.process("stale")).thenReturn(SessionEventStore.ApplyResult.STALE);
        KafkaSessionConsumer worker = new KafkaSessionConsumer(consumer, processor, TIMEOUT);

        KafkaSessionConsumer.BatchResult batch = worker.pollAndApplyDetailed();

        assertEquals(new KafkaSessionConsumer.BatchResult(3, 1, 1, 1), batch);
        verify(consumer).commitSync();
    }

    @Test
    void persistedRecordsBecomeDuplicatesAfterOffsetCommitFailure() {
        Consumer<String, String> consumer = mock(Consumer.class);
        SessionEventProcessor processor = mock(SessionEventProcessor.class);
        ConsumerRecords<String, String> sameBatch = records(List.of(
                new ConsumerRecord<>("sessions", 0, 0L, "session-1", "payload-1"),
                new ConsumerRecord<>("sessions", 0, 1L, "session-2", "payload-2")));
        when(consumer.poll(TIMEOUT)).thenReturn(sameBatch, sameBatch);
        when(processor.process("payload-1")).thenReturn(
                SessionEventStore.ApplyResult.APPLIED,
                SessionEventStore.ApplyResult.DUPLICATE);
        when(processor.process("payload-2")).thenReturn(
                SessionEventStore.ApplyResult.APPLIED,
                SessionEventStore.ApplyResult.DUPLICATE);
        doThrow(new IllegalStateException("commit unavailable"))
                .doNothing()
                .when(consumer).commitSync();
        KafkaSessionConsumer worker = new KafkaSessionConsumer(consumer, processor, TIMEOUT);

        assertThrows(IllegalStateException.class, worker::pollAndApplyDetailed);
        KafkaSessionConsumer.BatchResult replay = worker.pollAndApplyDetailed();

        assertEquals(new KafkaSessionConsumer.BatchResult(2, 0, 2, 0), replay);
        verify(processor, org.mockito.Mockito.times(2)).process("payload-1");
        verify(processor, org.mockito.Mockito.times(2)).process("payload-2");
        verify(processor).recordBatchCommitFailure(org.mockito.ArgumentMatchers.any());
        verify(consumer, org.mockito.Mockito.times(2)).commitSync();
    }

    @Test
    void commitFailureIsObservableAfterTheStateWriteAndRemainsRetryable() {
        Consumer<String, String> consumer = mock(Consumer.class);
        SessionEventStore store = mock(SessionEventStore.class);
        TransactionMetricsAggregator metrics =
                new TransactionMetricsAggregator(Duration.ofMinutes(1));
        SessionEventProcessor processor = new SessionEventProcessor(
                new ObjectMapper().registerModule(new JavaTimeModule()), store, metrics);
        when(consumer.poll(TIMEOUT)).thenReturn(records(List.of(
                new ConsumerRecord<>("sessions", 0, 0L, "session-1", """
                        {
                          "eventId": "evt-commit",
                          "sessionId": "session-22",
                          "principalId": "principal-33",
                          "action": "STARTED",
                          "version": 1,
                          "occurredAt": "2026-12-07T10:00:00Z",
                          "expiresAt": "2026-12-08T10:00:00Z"
                        }
                        """))));
        when(store.apply(org.mockito.ArgumentMatchers.any(SessionLifecycleEvent.class)))
                .thenReturn(SessionEventStore.ApplyResult.APPLIED);
        doThrow(new IllegalStateException("commit unavailable")).when(consumer).commitSync();
        KafkaSessionConsumer worker = new KafkaSessionConsumer(consumer, processor, TIMEOUT);

        assertThrows(IllegalStateException.class, worker::pollAndApplyDetailed);

        var snapshot = processor.metricsSnapshot(java.time.Instant.now().plusSeconds(1));
        assertEquals(1, snapshot.sessionEventAppliedCount());
        assertEquals(1, snapshot.sessionBatchCommitFailureCount());
        verify(store).apply(org.mockito.ArgumentMatchers.any(SessionLifecycleEvent.class));
        verify(consumer).commitSync();
    }

    @Test
    void rejectsBatchCountersThatCannotConserveReadEvents() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new KafkaSessionConsumer.BatchResult(3, 1, 1, 0));
        assertThrows(
                IllegalArgumentException.class,
                () -> new KafkaSessionConsumer.BatchResult(1, -1, 2, 0));
    }

    @Test
    void closesTheUnderlyingKafkaConsumer() {
        Consumer<String, String> consumer = mock(Consumer.class);
        KafkaSessionConsumer worker = new KafkaSessionConsumer(
                consumer, mock(SessionEventProcessor.class), TIMEOUT);

        worker.close();

        verify(consumer).close();
    }

    @Test
    void rejectsMissingDependenciesAndNonPositivePollTimeouts() {
        Consumer<String, String> consumer = mock(Consumer.class);
        SessionEventProcessor processor = mock(SessionEventProcessor.class);

        assertThrows(NullPointerException.class,
                () -> new KafkaSessionConsumer(null, processor, TIMEOUT));
        assertThrows(NullPointerException.class,
                () -> new KafkaSessionConsumer(consumer, null, TIMEOUT));
        assertThrows(IllegalArgumentException.class,
                () -> new KafkaSessionConsumer(consumer, processor, Duration.ZERO));
        assertThrows(IllegalArgumentException.class,
                () -> new KafkaSessionConsumer(consumer, processor, Duration.ofSeconds(-1)));
    }

    private ConsumerRecords<String, String> records(
            List<ConsumerRecord<String, String>> events) {
        TopicPartition partition = new TopicPartition("sessions", 0);
        return new ConsumerRecords<>(Map.of(partition, events));
    }
}

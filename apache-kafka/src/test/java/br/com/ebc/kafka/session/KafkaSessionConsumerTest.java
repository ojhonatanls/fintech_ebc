package br.com.ebc.kafka.session;

import br.com.ebc.dynamodb.session.SessionEventStore;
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

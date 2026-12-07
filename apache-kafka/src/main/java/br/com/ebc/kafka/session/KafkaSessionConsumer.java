package br.com.ebc.kafka.session;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;

import java.time.Duration;
import java.util.Objects;

public class KafkaSessionConsumer implements AutoCloseable {

    private final Consumer<String, String> consumer;
    private final SessionEventProcessor processor;
    private final Duration pollTimeout;

    public KafkaSessionConsumer(
            Consumer<String, String> consumer,
            SessionEventProcessor processor,
            Duration pollTimeout) {
        this.consumer = Objects.requireNonNull(consumer, "Kafka consumer is required");
        this.processor = Objects.requireNonNull(processor, "Event processor is required");
        if (pollTimeout == null || pollTimeout.isZero() || pollTimeout.isNegative()) {
            throw new IllegalArgumentException("pollTimeout must be positive");
        }
        this.pollTimeout = pollTimeout;
    }

    public int pollAndApply() {
        ConsumerRecords<String, String> records = consumer.poll(pollTimeout);
        for (ConsumerRecord<String, String> record : records) {
            processor.process(record.value());
        }
        if (!records.isEmpty()) {
            consumer.commitSync();
        }
        return records.count();
    }

    @Override
    public void close() {
        consumer.close();
    }
}

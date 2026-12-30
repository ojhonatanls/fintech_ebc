// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.kafka.session;

import br.com.ebc.dynamodb.session.SessionEventStore;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
        return pollAndApplyDetailed().readCount();
    }

    public BatchResult pollAndApplyDetailed() {
        ConsumerRecords<String, String> records = consumer.poll(pollTimeout);
        int applied = 0;
        int duplicate = 0;
        int stale = 0;
        for (ConsumerRecord<String, String> record : records) {
            SessionEventStore.ApplyResult result = processor.process(record.value());
            switch (result) {
                case APPLIED -> applied++;
                case DUPLICATE -> duplicate++;
                case STALE -> stale++;
            }
        }
        if (!records.isEmpty()) {
            try {
                consumer.commitSync();
            } catch (RuntimeException failure) {
                processor.recordBatchCommitFailure(
                        Instant.now().truncatedTo(ChronoUnit.SECONDS));
                throw failure;
            }
        }
        return new BatchResult(records.count(), applied, duplicate, stale);
    }

    @Override
    public void close() {
        consumer.close();
    }

    public record BatchResult(int readCount, int appliedCount, int duplicateCount, int staleCount) {
        public BatchResult {
            if (readCount < 0 || appliedCount < 0 || duplicateCount < 0 || staleCount < 0
                    || appliedCount + duplicateCount + staleCount != readCount) {
                throw new IllegalArgumentException("EBC_SES_BATCH_COUNTS_INVALID");
            }
        }
    }
}

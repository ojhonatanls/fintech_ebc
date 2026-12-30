// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.kafka.session;

import br.com.ebc.dynamodb.session.SessionAction;
import br.com.ebc.dynamodb.session.SessionEventStore;
import br.com.ebc.dynamodb.session.SessionLifecycleEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SessionConsumerVolumeTest {

    @Test
    void processesTenThousandEventsAcrossTwentyBoundedKafkaBatches() throws Exception {
        int batchSize = 500;
        int totalEvents = 10_000;
        AtomicInteger appliedEvents = new AtomicInteger();
        SessionEventStore store = event -> {
            appliedEvents.incrementAndGet();
            return SessionEventStore.ApplyResult.APPLIED;
        };
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        SessionEventProcessor processor = new SessionEventProcessor(mapper, store);
        Consumer<String, String> kafkaConsumer = mock(Consumer.class);
        List<ConsumerRecords<String, String>> batches = new ArrayList<>();

        for (int batchNumber = 0; batchNumber < totalEvents / batchSize; batchNumber++) {
            List<ConsumerRecord<String, String>> records = new ArrayList<>();
            for (int eventNumber = 0; eventNumber < batchSize; eventNumber++) {
                int version = batchNumber * batchSize + eventNumber + 1;
                SessionLifecycleEvent event = new SessionLifecycleEvent(
                        "event-" + version,
                        "session-" + version,
                        "principal-" + version,
                        SessionAction.STARTED,
                        version,
                        Instant.parse("2026-12-07T10:00:00Z"),
                        Instant.parse("2026-12-08T10:00:00Z"));
                records.add(new ConsumerRecord<>(
                        "sessions", 0, version - 1L, event.sessionId(),
                        mapper.writeValueAsString(event)));
            }
            TopicPartition partition = new TopicPartition("sessions", 0);
            batches.add(new ConsumerRecords<>(Map.of(partition, records)));
        }

        Iterator<ConsumerRecords<String, String>> batchIterator = batches.iterator();
        when(kafkaConsumer.poll(Duration.ofSeconds(1)))
                .thenAnswer(invocation -> batchIterator.next());
        KafkaSessionConsumer worker = new KafkaSessionConsumer(
                kafkaConsumer, processor, Duration.ofSeconds(1));
        int processed = 0;
        for (int batch = 0; batch < batches.size(); batch++) {
            processed += worker.pollAndApply();
        }

        assertEquals(totalEvents, processed);
        assertEquals(totalEvents, appliedEvents.get());
        verify(kafkaConsumer, org.mockito.Mockito.times(20)).commitSync();
    }
}

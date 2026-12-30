// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.kafka.session;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;

import java.time.Duration;
import java.util.List;
import java.util.Properties;

public final class KafkaSessionConsumerFactory {

    private KafkaSessionConsumerFactory() {
    }

    public static KafkaSessionConsumer create(
            String bootstrapServers,
            String groupId,
            String topic,
            SessionEventProcessor processor) {
        required(bootstrapServers, "bootstrapServers");
        required(groupId, "groupId");
        required(topic, "topic");
        Consumer<String, String> consumer =
                new KafkaConsumer<>(properties(bootstrapServers, groupId));
        consumer.subscribe(List.of(topic));
        return new KafkaSessionConsumer(consumer, processor, Duration.ofSeconds(1));
    }

    public static Properties properties(String bootstrapServers, String groupId) {
        required(bootstrapServers, "bootstrapServers");
        required(groupId, "groupId");
        Properties properties = new Properties();
        properties.put("bootstrap.servers", bootstrapServers);
        properties.put("group.id", groupId);
        properties.put("key.deserializer", StringDeserializer.class.getName());
        properties.put("value.deserializer", StringDeserializer.class.getName());
        properties.put("enable.auto.commit", "false");
        properties.put("auto.offset.reset", "earliest");
        properties.put("isolation.level", "read_committed");
        properties.put("max.poll.records", "500");
        properties.put("max.poll.interval.ms", "300000");
        return properties;
    }

    private static void required(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
    }
}

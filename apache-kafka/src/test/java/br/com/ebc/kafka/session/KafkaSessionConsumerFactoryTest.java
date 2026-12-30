// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.kafka.session;

import org.junit.jupiter.api.Test;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class KafkaSessionConsumerFactoryTest {

    @Test
    void createsConsumerPropertiesForReadCommittedManualAcknowledgement() {
        Properties properties = KafkaSessionConsumerFactory.properties(
                "kafka.internal:9092", "session-events-v2");

        assertEquals("kafka.internal:9092", properties.getProperty("bootstrap.servers"));
        assertEquals("session-events-v2", properties.getProperty("group.id"));
        assertEquals("false", properties.getProperty("enable.auto.commit"));
        assertEquals("earliest", properties.getProperty("auto.offset.reset"));
        assertEquals("read_committed", properties.getProperty("isolation.level"));
        assertEquals("500", properties.getProperty("max.poll.records"));
        assertEquals(
                "org.apache.kafka.common.serialization.StringDeserializer",
                properties.getProperty("value.deserializer"));
    }

    @Test
    void rejectsMissingKafkaConnectionAndConsumerGroupSettings() {
        assertThrows(IllegalArgumentException.class,
                () -> KafkaSessionConsumerFactory.properties(null, "group"));
        assertThrows(IllegalArgumentException.class,
                () -> KafkaSessionConsumerFactory.properties("broker:9092", " "));
        assertThrows(IllegalArgumentException.class,
                () -> KafkaSessionConsumerFactory.create(
                        "broker:9092", "group", "", null));
    }
}

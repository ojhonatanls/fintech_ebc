// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.config.kafka;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaConfig {

    @Bean
    public NewTopic transacoesTopic() {
        return TopicBuilder.name("ebc-transacoes")
                .partitions(3)
                .replicas(1)
                .build();
    }

    @Bean
    public NewTopic notificacoesTopic() {
        return TopicBuilder.name("ebc-notificacoes")
                .partitions(1)
                .replicas(1)
                .build();
    }
}

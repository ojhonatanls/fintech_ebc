// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.worker.notificacao;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class EmailNotificationConsumer {

    private final ObjectMapper objectMapper;
    private final EmailSender emailSender;

    public EmailNotificationConsumer(ObjectMapper objectMapper, EmailSender emailSender) {
        this.objectMapper = objectMapper;
        this.emailSender = emailSender;
    }

    @KafkaListener(
            topics = "${ebc.notifications.topic}",
            groupId = "${spring.kafka.consumer.group-id}")
    public void processar(String payload) {
        if (payload == null || payload.isBlank()) {
            throw new IllegalArgumentException("Evento de notificacao vazio");
        }
        try {
            EmailNotification notification = objectMapper.readerFor(EmailNotification.class)
                    .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(payload);
            emailSender.sendStatement(notification);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Evento de notificacao fora do formato esperado", exception);
        }
    }
}

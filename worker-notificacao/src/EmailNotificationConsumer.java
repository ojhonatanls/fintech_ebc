package br.com.ebc.worker.notificacao;

import com.fasterxml.jackson.core.JsonProcessingException;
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
            emailSender.sendStatement(objectMapper.readValue(payload, EmailNotification.class));
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Evento de notificacao fora do formato esperado", exception);
        }
    }
}

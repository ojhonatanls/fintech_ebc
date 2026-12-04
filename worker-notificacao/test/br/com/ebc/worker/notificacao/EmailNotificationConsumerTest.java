package br.com.ebc.worker.notificacao;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class EmailNotificationConsumerTest {

    private final EmailSender emailSender = mock(EmailSender.class);
    private final EmailNotificationConsumer consumer =
            new EmailNotificationConsumer(new ObjectMapper(), emailSender);

    @Test
    void converteEventoKafkaEEncaminhaNotificacao() {
        UUID notificationId = UUID.randomUUID();
        String payload = """
                {
                  "notificationId": "%s",
                  "recipient": "cliente@example.com",
                  "subject": "Extrato mensal",
                  "body": "Seu extrato esta disponivel."
                }
                """.formatted(notificationId);

        consumer.processar(payload);

        verify(emailSender).sendStatement(new EmailNotification(
                notificationId,
                "cliente@example.com",
                "Extrato mensal",
                "Seu extrato esta disponivel."));
    }

    @Test
    void rejeitaEventoMalformadoSemEnviarMensagem() {
        assertThrows(IllegalArgumentException.class,
                () -> consumer.processar("{\"notificationId\":"));

        verifyNoInteractions(emailSender);
    }

    @Test
    void rejeitaEventoVazio() {
        assertThrows(IllegalArgumentException.class, () -> consumer.processar(" "));

        verifyNoInteractions(emailSender);
    }
}

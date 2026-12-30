// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.worker.notificacao;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSender;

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
    void aceitaCamposLegadosAdicionaisSemAlterarAEntrega() {
        UUID notificationId = UUID.randomUUID();
        String payload = """
                {
                  "notificationId": "%s",
                  "recipient": "cliente@example.com",
                  "subject": "Extrato mensal",
                  "body": "Seu extrato esta disponivel.",
                  "schemaVersion": "0.9",
                  "sentAt": null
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
    void payloadLegadoComDestinatarioNuloFalhaAntesDeEnviarEmail() {
        JavaMailSender mailSender = mock(JavaMailSender.class);
        EmailNotificationConsumer validatingConsumer = new EmailNotificationConsumer(
                new ObjectMapper(),
                new EmailSender(mailSender, "no-reply@ebc.local"));
        String payload = """
                {
                  "notificationId": "%s",
                  "recipient": null,
                  "subject": "Extrato mensal",
                  "body": "Seu extrato esta disponivel.",
                  "legacyRecipient": null
                }
                """.formatted(UUID.randomUUID());

        assertThrows(
                IllegalArgumentException.class,
                () -> validatingConsumer.processar(payload));

        verifyNoInteractions(mailSender);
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

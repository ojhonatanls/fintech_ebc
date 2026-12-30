// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.worker.notificacao;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.javamail.JavaMailSender;

import java.util.Properties;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EmailSenderTest {

    @Mock
    private JavaMailSender mailSender;

    @Test
    void enviaNotificacaoValidadaComoTextoSimples() {
        MimeMessage mimeMessage = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);
        EmailSender sender = new EmailSender(mailSender, "no-reply@ebc.local");
        EmailNotification notification = new EmailNotification(
                UUID.randomUUID(),
                "cliente@example.com",
                "Extrato mensal",
                "Seu extrato esta disponivel no aplicativo.");

        sender.sendStatement(notification);

        verify(mailSender).send(mimeMessage);
    }

    @Test
    void rejeitaAssuntoComQuebraDeLinhaAntesDoEnvio() {
        EmailSender sender = new EmailSender(mailSender, "no-reply@ebc.local");
        EmailNotification notification = new EmailNotification(
                UUID.randomUUID(),
                "cliente@example.com",
                "Extrato\r\nBcc: fraudador@example.com",
                "Conteudo");

        assertThrows(IllegalArgumentException.class, () -> sender.sendStatement(notification));
        verifyNoInteractions(mailSender);
    }
}

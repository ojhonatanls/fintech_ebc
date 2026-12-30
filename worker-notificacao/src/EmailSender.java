// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.worker.notificacao;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;

@Service
public class EmailSender {

    private static final int TAMANHO_MAXIMO_ASSUNTO = 150;
    private static final int TAMANHO_MAXIMO_CORPO = 100_000;

    private final JavaMailSender mailSender;
    private final String remetente;

    public EmailSender(
            JavaMailSender mailSender,
            @Value("${ebc.notifications.sender}") String remetente) {
        this.mailSender = mailSender;
        this.remetente = validarEndereco(remetente);
    }

    public void sendStatement(EmailNotification notification) {
        validarNotificacao(notification);
        try {
            MimeMessage mensagem = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(
                    mensagem, false, StandardCharsets.UTF_8.name());
            helper.setFrom(remetente);
            helper.setTo(validarEndereco(notification.recipient()));
            helper.setSubject(notification.subject().trim());
            helper.setText(notification.body(), false);
            mailSender.send(mensagem);
        } catch (MessagingException exception) {
            throw new IllegalStateException("Nao foi possivel montar a mensagem de notificacao", exception);
        }
    }

    private void validarNotificacao(EmailNotification notification) {
        if (notification == null) {
            throw new IllegalArgumentException("Notificacao obrigatoria");
        }
        if (notification.notificationId() == null) {
            throw new IllegalArgumentException("Identificador da notificacao obrigatorio");
        }
        validarEndereco(notification.recipient());
        if (notification.subject() == null
                || notification.subject().isBlank()
                || notification.subject().length() > TAMANHO_MAXIMO_ASSUNTO
                || contemControleDeCabecalho(notification.subject())) {
            throw new IllegalArgumentException("Assunto da notificacao invalido");
        }
        if (notification.body() == null
                || notification.body().isBlank()
                || notification.body().length() > TAMANHO_MAXIMO_CORPO) {
            throw new IllegalArgumentException("Conteudo da notificacao invalido");
        }
    }

    private String validarEndereco(String endereco) {
        if (endereco == null || endereco.isBlank()) {
            throw new IllegalArgumentException("Endereco de email obrigatorio");
        }
        try {
            InternetAddress address = new InternetAddress(endereco.trim(), true);
            address.validate();
            return address.getAddress();
        } catch (jakarta.mail.internet.AddressException exception) {
            throw new IllegalArgumentException("Endereco de email invalido", exception);
        }
    }

    private boolean contemControleDeCabecalho(String valor) {
        return valor.indexOf('\r') >= 0 || valor.indexOf('\n') >= 0;
    }
}

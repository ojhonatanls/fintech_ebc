package br.com.ebc.worker.notificacao;

import java.util.UUID;

public record EmailNotification(
        UUID notificationId,
        String recipient,
        String subject,
        String body) {
}

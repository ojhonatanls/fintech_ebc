// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.worker.notificacao;

import java.util.UUID;

public record EmailNotification(
        UUID notificationId,
        String recipient,
        String subject,
        String body) {
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.dynamodb.session;

import java.time.Instant;

public record SessionSnapshot(
        String sessionId,
        String principalId,
        SessionAction state,
        long version,
        String lastEventId,
        Instant occurredAt,
        Instant expiresAt) {
}

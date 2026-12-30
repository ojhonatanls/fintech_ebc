// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.dynamodb.session;

import java.time.Instant;
import java.util.Objects;

public record SessionLifecycleEvent(
        String eventId,
        String sessionId,
        String principalId,
        SessionAction action,
        long version,
        Instant occurredAt,
        Instant expiresAt) {

    public SessionLifecycleEvent {
        eventId = required(eventId, "eventId");
        sessionId = required(sessionId, "sessionId");
        principalId = required(principalId, "principalId");
        Objects.requireNonNull(action, "action is required");
        Objects.requireNonNull(occurredAt, "occurredAt is required");
        if (version < 1) {
            throw new IllegalArgumentException("version must be positive");
        }
        if (action != SessionAction.REVOKED) {
            Objects.requireNonNull(expiresAt, "expiresAt is required");
            if (!expiresAt.isAfter(occurredAt)) {
                throw new IllegalArgumentException("expiresAt must follow occurredAt");
            }
        }
    }

    public Instant effectiveExpiry() {
        return action == SessionAction.REVOKED ? occurredAt : expiresAt;
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value;
    }
}

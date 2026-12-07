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

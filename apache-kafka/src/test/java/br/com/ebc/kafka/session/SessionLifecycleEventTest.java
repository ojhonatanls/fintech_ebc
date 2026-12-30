// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.kafka.session;

import br.com.ebc.dynamodb.session.SessionAction;
import br.com.ebc.dynamodb.session.SessionLifecycleEvent;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SessionLifecycleEventTest {

    private static final Instant CREATED = Instant.parse("2026-12-07T10:00:00Z");

    @Test
    void usesTheEventTimeAsTtlForRevokedSessions() {
        SessionLifecycleEvent event = new SessionLifecycleEvent(
                "evt-1", "session-1", "principal-1", SessionAction.REVOKED,
                2, CREATED, null);

        assertEquals(CREATED, event.effectiveExpiry());
    }

    @Test
    void preservesRequestedExpiryForActiveSessions() {
        Instant expires = Instant.parse("2026-12-08T10:00:00Z");
        SessionLifecycleEvent event = new SessionLifecycleEvent(
                "evt-1", "session-1", "principal-1", SessionAction.STARTED,
                1, CREATED, expires);

        assertEquals(expires, event.effectiveExpiry());
    }

    @Test
    void rejectsBlankIdentifiersAndNonPositiveVersions() {
        assertThrows(IllegalArgumentException.class, () -> new SessionLifecycleEvent(
                " ", "session-1", "principal-1", SessionAction.STARTED,
                1, CREATED, CREATED.plusSeconds(60)));
        assertThrows(IllegalArgumentException.class, () -> new SessionLifecycleEvent(
                "evt-1", " ", "principal-1", SessionAction.STARTED,
                1, CREATED, CREATED.plusSeconds(60)));
        assertThrows(IllegalArgumentException.class, () -> new SessionLifecycleEvent(
                "evt-1", "session-1", "principal-1", SessionAction.STARTED,
                0, CREATED, CREATED.plusSeconds(60)));
    }

    @Test
    void rejectsExpiredStartedAndRenewedEvents() {
        assertThrows(IllegalArgumentException.class, () -> new SessionLifecycleEvent(
                "evt-1", "session-1", "principal-1", SessionAction.STARTED,
                1, CREATED, CREATED));
        assertThrows(IllegalArgumentException.class, () -> new SessionLifecycleEvent(
                "evt-2", "session-1", "principal-1", SessionAction.RENEWED,
                2, CREATED, CREATED.minusSeconds(1)));
    }
}

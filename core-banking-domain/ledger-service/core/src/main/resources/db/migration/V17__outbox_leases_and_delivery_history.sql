-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

ALTER TABLE outbox_event
    DROP CONSTRAINT ck_outbox_status;

ALTER TABLE outbox_event
    ADD COLUMN lease_token UUID,
    ADD COLUMN dead_lettered_at TIMESTAMP,
    ADD COLUMN replay_count INTEGER NOT NULL DEFAULT 0;

ALTER TABLE outbox_event
    ADD CONSTRAINT ck_outbox_status
        CHECK (status IN ('PENDENTE', 'PROCESSANDO', 'PUBLICADO', 'DEAD_LETTER')),
    ADD CONSTRAINT ck_outbox_replay_count
        CHECK (replay_count >= 0);

CREATE INDEX idx_outbox_dead_letter
    ON outbox_event (dead_lettered_at, created_at)
    WHERE status = 'DEAD_LETTER';

CREATE TABLE outbox_event_attempt (
    id              BIGSERIAL PRIMARY KEY,
    event_id        UUID NOT NULL REFERENCES outbox_event(id),
    attempt_number  INTEGER NOT NULL,
    lease_token     UUID,
    outcome         VARCHAR(32) NOT NULL,
    actor_id        VARCHAR(100) NOT NULL,
    detail          VARCHAR(500),
    occurred_at     TIMESTAMP NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_outbox_attempt_number CHECK (attempt_number >= 0),
    CONSTRAINT ck_outbox_attempt_outcome CHECK (
        outcome IN (
            'RESERVED',
            'PUBLISHED',
            'RETRY_SCHEDULED',
            'DEAD_LETTERED',
            'LEASE_RECOVERED',
            'REPLAYED'
        )
    )
);

CREATE INDEX idx_outbox_attempt_event
    ON outbox_event_attempt (event_id, id);

-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE TABLE ledger_settlement_batch (
    id BIGSERIAL PRIMARY KEY,
    batch_id VARCHAR(64) NOT NULL UNIQUE,
    reference_date DATE NOT NULL UNIQUE,
    transaction_count INTEGER NOT NULL,
    settled_volume NUMERIC(18, 2) NOT NULL,
    outbox_event_id UUID NOT NULL UNIQUE REFERENCES outbox_event(id),
    status VARCHAR(16) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_ledger_settlement_batch_count CHECK (transaction_count > 0),
    CONSTRAINT ck_ledger_settlement_batch_volume CHECK (settled_volume > 0),
    CONSTRAINT ck_ledger_settlement_batch_status CHECK (status = 'ENFILEIRADO')
);

CREATE INDEX idx_ledger_settlement_batch_date
    ON ledger_settlement_batch (reference_date DESC, id DESC);

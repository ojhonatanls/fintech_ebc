-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE TABLE ledger_settlement_batch_item (
    id BIGSERIAL PRIMARY KEY,
    batch_id BIGINT NOT NULL REFERENCES ledger_settlement_batch(id),
    transacao_id BIGINT NOT NULL REFERENCES transacao(id),
    rail VARCHAR(16) NOT NULL,
    amount NUMERIC(18,2) NOT NULL,
    settled_at TIMESTAMP NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'INCLUSO',
    CONSTRAINT ck_ledger_settlement_item_amount CHECK (amount > 0),
    CONSTRAINT ck_ledger_settlement_item_rail CHECK (rail IN ('PIX', 'TED')),
    CONSTRAINT ck_ledger_settlement_item_status CHECK (status IN ('INCLUSO', 'CONFERIDO')),
    CONSTRAINT uk_ledger_settlement_batch_item UNIQUE (batch_id, transacao_id)
);

CREATE INDEX idx_ledger_settlement_item_transaction
    ON ledger_settlement_batch_item(transacao_id, batch_id);

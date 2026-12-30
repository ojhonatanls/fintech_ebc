-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

ALTER TABLE ledger_settlement_batch
    ADD COLUMN source_digest VARCHAR(64);

UPDATE ledger_settlement_batch batch
SET source_digest = outbox.payload::jsonb ->> 'sourceDigest'
FROM outbox_event outbox
WHERE outbox.id = batch.outbox_event_id
  AND outbox.event_type = 'LEDGER_SETTLEMENT_BATCH_V1';

ALTER TABLE ledger_settlement_batch
    ALTER COLUMN source_digest SET NOT NULL;

ALTER TABLE ledger_settlement_batch
    ADD CONSTRAINT ck_ledger_settlement_batch_source_digest
        CHECK (source_digest ~ '^[0-9a-f]{64}$');

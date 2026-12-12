ALTER TABLE ledger_settlement_batch
    DROP CONSTRAINT ck_ledger_settlement_batch_status;

ALTER TABLE ledger_settlement_batch
    ADD CONSTRAINT ck_ledger_settlement_batch_status
        CHECK (status IN ('ENFILEIRADO', 'PUBLICADO', 'FALHA_FINAL'));

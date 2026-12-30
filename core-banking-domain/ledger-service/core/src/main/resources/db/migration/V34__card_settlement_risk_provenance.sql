-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

ALTER TABLE transacao
    ADD COLUMN risk_assessment_digest VARCHAR(64);

ALTER TABLE transacao
    ADD CONSTRAINT ck_transacao_risk_assessment_digest
        CHECK (
            risk_assessment_digest IS NULL
            OR (
                tipo IN ('COMPRA_CARTAO_CREDITO', 'COMPRA_CARTAO_DEBITO')
                AND risk_assessment_digest ~ '^[0-9a-f]{64}$'
            )
        );

ALTER TABLE cartao_pre_autorizacao_captura
    ADD COLUMN risk_assessment_digest VARCHAR(64);

ALTER TABLE cartao_pre_autorizacao_captura
    ADD CONSTRAINT ck_cartao_captura_risk_assessment_digest
        CHECK (
            risk_assessment_digest IS NULL
            OR risk_assessment_digest ~ '^[0-9a-f]{64}$'
        );

ALTER TABLE ledger_settlement_batch_item
    ADD COLUMN risk_assessment_digest VARCHAR(64);

ALTER TABLE ledger_settlement_batch_item
    DROP CONSTRAINT ck_ledger_settlement_item_rail;

ALTER TABLE ledger_settlement_batch_item
    ADD CONSTRAINT ck_ledger_settlement_item_rail
        CHECK (rail IN ('PIX', 'TED', 'BOLETO', 'CARD'));

ALTER TABLE ledger_settlement_batch_item
    ADD CONSTRAINT ck_ledger_settlement_item_risk_digest
        CHECK (
            risk_assessment_digest IS NULL
            OR (
                rail = 'CARD'
                AND risk_assessment_digest ~ '^[0-9a-f]{64}$'
            )
        );

ALTER TABLE ledger_settlement_reconciliation_line
    ADD COLUMN risk_assessment_digest VARCHAR(64);

ALTER TABLE ledger_settlement_reconciliation_line
    DROP CONSTRAINT ck_settlement_reconciliation_line_amounts;

ALTER TABLE ledger_settlement_reconciliation_line
    ADD CONSTRAINT ck_settlement_reconciliation_line_amounts
        CHECK (
            (expected_amount IS NULL AND expected_rail IS NULL)
            OR (
                expected_amount IS NOT NULL
                AND expected_rail IS NOT NULL
                AND expected_rail IN ('PIX', 'TED', 'BOLETO', 'CARD')
            )
        );

ALTER TABLE ledger_settlement_reconciliation_line
    DROP CONSTRAINT ck_settlement_reconciliation_line_observed;

ALTER TABLE ledger_settlement_reconciliation_line
    ADD CONSTRAINT ck_settlement_reconciliation_line_observed
        CHECK (
            observed_count >= 0
            AND (observed_amount IS NULL OR observed_amount >= 0)
            AND (
                observed_rail IS NULL
                OR observed_rail IN ('PIX', 'TED', 'BOLETO', 'CARD')
            )
            AND (
                (observed_count = 0 AND observed_amount IS NULL AND observed_rail IS NULL)
                OR (observed_count > 0 AND observed_amount IS NOT NULL)
            )
            AND variance = COALESCE(expected_amount, 0) - COALESCE(observed_amount, 0)
        );

ALTER TABLE ledger_settlement_reconciliation_line
    ADD CONSTRAINT ck_settlement_reconciliation_line_risk_digest
        CHECK (
            risk_assessment_digest IS NULL
            OR (
                expected_rail = 'CARD'
                AND risk_assessment_digest ~ '^[0-9a-f]{64}$'
            )
        );

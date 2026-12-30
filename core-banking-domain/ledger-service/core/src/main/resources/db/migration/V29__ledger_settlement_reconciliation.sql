-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE TABLE ledger_settlement_reconciliation (
    reconciliation_id UUID PRIMARY KEY,
    batch_id BIGINT NOT NULL REFERENCES ledger_settlement_batch(id),
    submission_id UUID NOT NULL,
    input_digest CHAR(64) NOT NULL,
    source_digest CHAR(64) NOT NULL,
    outbox_event_id UUID NOT NULL UNIQUE REFERENCES outbox_event(id),
    expected_count INTEGER NOT NULL,
    observed_count INTEGER NOT NULL,
    matched_count INTEGER NOT NULL,
    expected_volume NUMERIC(18,2) NOT NULL,
    observed_volume NUMERIC(18,2) NOT NULL,
    matched_volume NUMERIC(18,2) NOT NULL,
    net_variance NUMERIC(18,2) NOT NULL,
    status VARCHAR(16) NOT NULL,
    created_at TIMESTAMP NOT NULL,
    CONSTRAINT ck_settlement_reconciliation_digest
        CHECK (input_digest ~ '^[0-9a-f]{64}$' AND source_digest ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_settlement_reconciliation_counts
        CHECK (
            expected_count > 0
            AND observed_count >= 0
            AND matched_count >= 0
            AND matched_count <= expected_count
            AND matched_count <= observed_count
        ),
    CONSTRAINT ck_settlement_reconciliation_volumes
        CHECK (
            expected_volume >= 0
            AND observed_volume >= 0
            AND matched_volume >= 0
            AND matched_volume <= expected_volume
            AND net_variance = expected_volume - observed_volume
        ),
    CONSTRAINT ck_settlement_reconciliation_status
        CHECK (
            status IN ('RECONCILED', 'DIVERGENT')
            AND (
                status != 'RECONCILED'
                OR (
                    expected_count = observed_count
                    AND matched_count = expected_count
                    AND matched_volume = expected_volume
                    AND net_variance = 0
                )
            )
        ),
    CONSTRAINT uk_settlement_reconciliation_submission
        UNIQUE (batch_id, submission_id)
);

CREATE INDEX idx_settlement_reconciliation_batch_created
    ON ledger_settlement_reconciliation(batch_id, created_at DESC);

CREATE TABLE ledger_settlement_reconciliation_line (
    id BIGSERIAL PRIMARY KEY,
    reconciliation_id UUID NOT NULL
        REFERENCES ledger_settlement_reconciliation(reconciliation_id) ON DELETE CASCADE,
    transacao_id BIGINT NOT NULL,
    expected_rail VARCHAR(16),
    observed_rail VARCHAR(16),
    expected_amount NUMERIC(18,2),
    observed_amount NUMERIC(18,2),
    observed_count INTEGER NOT NULL,
    variance NUMERIC(18,2) NOT NULL,
    outcome VARCHAR(32) NOT NULL,
    CONSTRAINT ck_settlement_reconciliation_line_amounts
        CHECK (
            (expected_amount IS NULL AND expected_rail IS NULL)
            OR (
                expected_amount IS NOT NULL
                AND expected_rail IS NOT NULL
                AND expected_rail IN ('PIX', 'TED')
            )
        ),
    CONSTRAINT ck_settlement_reconciliation_line_observed
        CHECK (
            observed_count >= 0
            AND (observed_amount IS NULL OR observed_amount >= 0)
            AND (observed_rail IS NULL OR observed_rail IN ('PIX', 'TED'))
            AND (
                (observed_count = 0 AND observed_amount IS NULL AND observed_rail IS NULL)
                OR (observed_count > 0 AND observed_amount IS NOT NULL)
            )
            AND variance = COALESCE(expected_amount, 0) - COALESCE(observed_amount, 0)
        ),
    CONSTRAINT ck_settlement_reconciliation_line_outcome
        CHECK (
            outcome IN (
                'CONFERIDO',
                'DUPLICATE_REFERENCE',
                'MISSING_INTERNAL',
                'MISSING_BANK',
                'RAIL_MISMATCH',
                'AMOUNT_MISMATCH'
            )
            AND (
                outcome != 'CONFERIDO'
                OR (
                    expected_amount IS NOT NULL
                    AND expected_rail IS NOT NULL
                    AND observed_amount IS NOT NULL
                    AND observed_rail IS NOT NULL
                    AND observed_count = 1
                    AND expected_amount = observed_amount
                    AND expected_rail = observed_rail
                )
            )
            AND (outcome != 'DUPLICATE_REFERENCE' OR observed_count > 1)
            AND (
                outcome != 'MISSING_INTERNAL'
                OR (expected_amount IS NULL AND observed_count > 0)
            )
            AND (
                outcome != 'MISSING_BANK'
                OR (expected_amount IS NOT NULL AND observed_count = 0)
            )
            AND (
                outcome != 'RAIL_MISMATCH'
                OR (
                    expected_amount IS NOT NULL
                    AND expected_rail IS NOT NULL
                    AND observed_count = 1
                    AND observed_rail IS NOT NULL
                    AND expected_rail != observed_rail
                )
            )
            AND (
                outcome != 'AMOUNT_MISMATCH'
                OR (
                    expected_amount IS NOT NULL
                    AND observed_amount IS NOT NULL
                    AND observed_count = 1
                    AND expected_rail IS NOT NULL
                    AND observed_rail IS NOT NULL
                    AND expected_rail = observed_rail
                    AND expected_amount != observed_amount
                )
            )
        ),
    CONSTRAINT uk_settlement_reconciliation_transaction
        UNIQUE (reconciliation_id, transacao_id)
);

CREATE INDEX idx_settlement_reconciliation_line_outcome
    ON ledger_settlement_reconciliation_line(reconciliation_id, outcome, transacao_id);

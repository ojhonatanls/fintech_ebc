-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE TABLE pix_med_refund_reconciliation (
    reconciliation_id UUID PRIMARY KEY,
    reference_date DATE NOT NULL,
    submission_id UUID NOT NULL,
    input_digest CHAR(64) NOT NULL,
    source_digest CHAR(64) NOT NULL,
    expected_count INTEGER,
    observed_count INTEGER NOT NULL,
    expected_volume NUMERIC(18,2) NOT NULL,
    observed_volume NUMERIC(18,2) NOT NULL,
    net_variance NUMERIC(18,2) NOT NULL,
    status VARCHAR(16) NOT NULL,
    outbox_event_id UUID NOT NULL UNIQUE REFERENCES outbox_event(id),
    created_at TIMESTAMP NOT NULL,
    CONSTRAINT ck_pix_med_reconciliation_digests
        CHECK (
            input_digest ~ '^[0-9a-f]{64}$'
            AND source_digest ~ '^[0-9a-f]{64}$'
        ),
    CONSTRAINT ck_pix_med_reconciliation_counts
        CHECK (
            (expected_count IS NULL OR expected_count >= 0)
            AND observed_count >= 0
        ),
    CONSTRAINT ck_pix_med_reconciliation_volumes
        CHECK (
            expected_volume >= 0
            AND observed_volume >= 0
            AND net_variance = expected_volume - observed_volume
        ),
    CONSTRAINT ck_pix_med_reconciliation_status
        CHECK (
            status IN ('RECONCILED', 'DIVERGENT')
            AND (
                status != 'RECONCILED'
                OR (
                    (expected_count IS NULL OR expected_count = observed_count)
                    AND expected_volume = observed_volume
                    AND net_variance = 0
                )
            )
        ),
    CONSTRAINT uk_pix_med_reconciliation_submission
        UNIQUE (reference_date, submission_id)
);

CREATE INDEX idx_pix_med_reconciliation_status_date
    ON pix_med_refund_reconciliation(status, reference_date DESC, created_at DESC);

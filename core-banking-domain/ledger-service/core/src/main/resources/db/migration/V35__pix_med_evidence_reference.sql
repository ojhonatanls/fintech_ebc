-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

ALTER TABLE pix_med_refund_reconciliation
    ADD COLUMN evidence_object_key VARCHAR(512),
    ADD COLUMN evidence_object_sha256 CHAR(64),
    ADD CONSTRAINT ck_pix_med_reconciliation_evidence_reference
        CHECK (
            (
                evidence_object_key IS NULL
                AND evidence_object_sha256 IS NULL
            )
            OR (
                evidence_object_key IS NOT NULL
                AND evidence_object_sha256 IS NOT NULL
                AND evidence_object_sha256 ~ '^[0-9a-f]{64}$'
                AND evidence_object_key ~ (
                    '^settlements/pix-med/reference_date='
                    || reference_date::text
                    || '/batch=[A-Za-z0-9][A-Za-z0-9._:-]{0,63}/[0-9a-f]{64}[.]jsonl$'
                )
                AND right(evidence_object_key, 71)
                    = '/' || evidence_object_sha256 || '.jsonl'
            )
        );

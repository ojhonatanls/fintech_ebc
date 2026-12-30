-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE TABLE limite_diario (
    id         BIGSERIAL PRIMARY KEY,
    conta_id   BIGINT NOT NULL REFERENCES conta(id),
    data       DATE NOT NULL,
    total      NUMERIC(15,2) NOT NULL DEFAULT 0,
    UNIQUE (conta_id, data)
);

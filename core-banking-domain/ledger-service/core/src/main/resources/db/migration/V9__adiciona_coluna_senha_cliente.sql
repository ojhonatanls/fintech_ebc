-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

ALTER TABLE cliente ADD COLUMN IF NOT EXISTS senha VARCHAR(255);

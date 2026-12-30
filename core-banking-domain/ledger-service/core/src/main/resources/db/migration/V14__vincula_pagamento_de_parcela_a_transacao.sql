-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

ALTER TABLE transacao
    ADD COLUMN emprestimo_id BIGINT REFERENCES emprestimo(id),
    ADD COLUMN parcela_id BIGINT REFERENCES parcela(id);

CREATE UNIQUE INDEX uk_transacao_pagamento_parcela
    ON transacao (parcela_id)
    WHERE parcela_id IS NOT NULL;

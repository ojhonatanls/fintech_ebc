-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

ALTER TABLE fatura_cartao
    ADD COLUMN pagamento_minimo NUMERIC(15,2) NOT NULL DEFAULT 0,
    ADD COLUMN saldo_rotativo NUMERIC(15,2) NOT NULL DEFAULT 0,
    ADD COLUMN juros_rotativo NUMERIC(15,2) NOT NULL DEFAULT 0,
    ADD COLUMN saldo_proxima_fatura NUMERIC(15,2) NOT NULL DEFAULT 0;

ALTER TABLE fatura_cartao
    ADD CONSTRAINT ck_fatura_rotativo
        CHECK (
            pagamento_minimo >= 0
            AND saldo_rotativo >= 0
            AND juros_rotativo >= 0
            AND saldo_proxima_fatura >= 0
        );

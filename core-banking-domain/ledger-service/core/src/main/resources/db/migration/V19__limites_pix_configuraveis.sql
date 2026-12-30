-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE TABLE limite_pix_configuracao (
    conta_id BIGINT PRIMARY KEY REFERENCES conta(id),
    limite_diario NUMERIC(15, 2) NOT NULL,
    limite_noturno NUMERIC(15, 2) NOT NULL,
    limite_diario_pendente NUMERIC(15, 2),
    limite_diario_efetivo_em TIMESTAMP,
    limite_noturno_pendente NUMERIC(15, 2),
    limite_noturno_efetivo_em TIMESTAMP,
    atualizado_em TIMESTAMP NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_limite_pix_diario CHECK (limite_diario > 0),
    CONSTRAINT ck_limite_pix_noturno CHECK (limite_noturno > 0),
    CONSTRAINT ck_limite_pix_diario_pendente CHECK (
        (limite_diario_pendente IS NULL AND limite_diario_efetivo_em IS NULL)
        OR (limite_diario_pendente > 0 AND limite_diario_efetivo_em IS NOT NULL)
    ),
    CONSTRAINT ck_limite_pix_noturno_pendente CHECK (
        (limite_noturno_pendente IS NULL AND limite_noturno_efetivo_em IS NULL)
        OR (limite_noturno_pendente > 0 AND limite_noturno_efetivo_em IS NOT NULL)
    )
);

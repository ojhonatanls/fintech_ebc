-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE TABLE pix_devolucao (
    id                       BIGSERIAL PRIMARY KEY,
    refund_id                VARCHAR(100) NOT NULL UNIQUE,
    transacao_original_id    BIGINT NOT NULL REFERENCES transacao(id),
    transacao_devolucao_id   BIGINT UNIQUE REFERENCES transacao(id),
    cliente_id               BIGINT NOT NULL REFERENCES cliente(id),
    chave_idempotencia       UUID NOT NULL UNIQUE,
    fingerprint              CHAR(64) NOT NULL,
    valor                    NUMERIC(15, 2) NOT NULL,
    motivo                   VARCHAR(30) NOT NULL,
    status                   VARCHAR(20) NOT NULL DEFAULT 'PROCESSANDO',
    criado_em                TIMESTAMP NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_pix_devolucao_valor CHECK (valor > 0),
    CONSTRAINT ck_pix_devolucao_motivo
        CHECK (motivo IN ('FRAUD', 'OPERATIONAL_FAILURE')),
    CONSTRAINT ck_pix_devolucao_status
        CHECK (status IN ('PROCESSANDO', 'CONCLUIDA')),
    CONSTRAINT ck_pix_devolucao_transacao
        CHECK (
            (status = 'PROCESSANDO' AND transacao_devolucao_id IS NULL)
            OR (status = 'CONCLUIDA' AND transacao_devolucao_id IS NOT NULL)
        ),
    CONSTRAINT ck_pix_devolucao_transacoes_distintas
        CHECK (
            transacao_devolucao_id IS NULL
            OR transacao_original_id <> transacao_devolucao_id
        )
);

CREATE INDEX idx_pix_devolucao_original_status
    ON pix_devolucao (transacao_original_id, status, criado_em);

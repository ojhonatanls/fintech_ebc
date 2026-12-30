-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

ALTER TABLE conta
    ALTER COLUMN saldo TYPE NUMERIC(15, 2)
    USING saldo::NUMERIC(15, 2);

CREATE TABLE lancamento_contabil (
    id              BIGSERIAL PRIMARY KEY,
    transacao_id    BIGINT NOT NULL REFERENCES transacao(id),
    conta_id        BIGINT REFERENCES conta(id),
    conta_contabil  VARCHAR(60),
    lado            VARCHAR(10) NOT NULL,
    valor           NUMERIC(15, 2) NOT NULL,
    criado_em       TIMESTAMP NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_lancamento_lado CHECK (lado IN ('DEBITO', 'CREDITO')),
    CONSTRAINT ck_lancamento_valor CHECK (valor > 0),
    CONSTRAINT ck_lancamento_conta CHECK (
        (conta_id IS NOT NULL AND conta_contabil IS NULL)
        OR (conta_id IS NULL AND conta_contabil IS NOT NULL)
    )
);

CREATE INDEX idx_lancamento_transacao
    ON lancamento_contabil (transacao_id, id);

CREATE INDEX idx_lancamento_conta_criado
    ON lancamento_contabil (conta_id, criado_em DESC)
    WHERE conta_id IS NOT NULL;

CREATE UNIQUE INDEX uk_lancamento_transacao_conta_lado
    ON lancamento_contabil (transacao_id, conta_id, lado)
    WHERE conta_id IS NOT NULL;

CREATE UNIQUE INDEX uk_lancamento_transacao_contabil_lado
    ON lancamento_contabil (transacao_id, conta_contabil, lado)
    WHERE conta_contabil IS NOT NULL;

CREATE TABLE transferencia_idempotencia (
    chave_idempotencia UUID PRIMARY KEY,
    fingerprint        CHAR(64) NOT NULL,
    transacao_id        BIGINT UNIQUE REFERENCES transacao(id),
    criada_em           TIMESTAMP NOT NULL DEFAULT NOW()
);

CREATE TABLE outbox_event (
    id                  UUID PRIMARY KEY,
    aggregate_id        BIGINT NOT NULL,
    event_type          VARCHAR(100) NOT NULL,
    payload             TEXT NOT NULL,
    status              VARCHAR(20) NOT NULL DEFAULT 'PENDENTE',
    attempts            INTEGER NOT NULL DEFAULT 0,
    available_at        TIMESTAMP NOT NULL DEFAULT NOW(),
    lease_until         TIMESTAMP,
    created_at          TIMESTAMP NOT NULL DEFAULT NOW(),
    published_at        TIMESTAMP,
    last_error          VARCHAR(500),
    CONSTRAINT ck_outbox_status CHECK (status IN ('PENDENTE', 'PROCESSANDO', 'PUBLICADO')),
    CONSTRAINT ck_outbox_attempts CHECK (attempts >= 0)
);

CREATE INDEX idx_outbox_dispatch
    ON outbox_event (status, available_at, created_at);

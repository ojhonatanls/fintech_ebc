-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE TABLE fatura_cartao (
    id              BIGSERIAL PRIMARY KEY,
    fatura_id       UUID NOT NULL UNIQUE,
    cartao_id       BIGINT NOT NULL REFERENCES cartao(id),
    periodo_inicio  DATE NOT NULL,
    periodo_fim     DATE NOT NULL,
    data_vencimento DATE NOT NULL,
    valor_total     NUMERIC(15,2) NOT NULL,
    valor_pago      NUMERIC(15,2) NOT NULL DEFAULT 0,
    status          VARCHAR(20) NOT NULL,
    fechada_em      TIMESTAMP NOT NULL,
    paga_em         TIMESTAMP,
    CONSTRAINT ck_fatura_periodo CHECK (periodo_fim >= periodo_inicio),
    CONSTRAINT ck_fatura_valores CHECK (valor_total >= 0 AND valor_pago >= 0 AND valor_pago <= valor_total),
    CONSTRAINT uk_fatura_periodo UNIQUE (cartao_id, periodo_inicio, periodo_fim)
);

CREATE INDEX idx_fatura_cartao_vencimento
    ON fatura_cartao (cartao_id, data_vencimento DESC);

CREATE TABLE fatura_cartao_item (
    id           BIGSERIAL PRIMARY KEY,
    fatura_id    BIGINT NOT NULL REFERENCES fatura_cartao(id),
    transacao_id BIGINT NOT NULL REFERENCES transacao(id),
    descricao    VARCHAR(255) NOT NULL,
    valor        NUMERIC(15,2) NOT NULL,
    compra_em    TIMESTAMP NOT NULL,
    CONSTRAINT ck_fatura_item_valor CHECK (valor > 0),
    CONSTRAINT uk_fatura_item_transacao UNIQUE (transacao_id)
);

ALTER TABLE transacao
    ADD COLUMN cartao_id BIGINT REFERENCES cartao(id),
    ADD COLUMN fatura_id UUID REFERENCES fatura_cartao(fatura_id),
    ADD COLUMN chave_idempotencia UUID;

CREATE INDEX idx_transacao_cartao_data
    ON transacao (cartao_id, criado_em DESC);

CREATE UNIQUE INDEX uk_transacao_chave_idempotencia
    ON transacao (chave_idempotencia)
    WHERE chave_idempotencia IS NOT NULL;

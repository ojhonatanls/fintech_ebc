-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE TABLE cartao_contestacao (
    id BIGSERIAL PRIMARY KEY,
    contestacao_id UUID NOT NULL UNIQUE,
    chave_idempotencia UUID NOT NULL UNIQUE,
    transacao_original_id BIGINT NOT NULL REFERENCES transacao(id),
    cartao_id BIGINT NOT NULL REFERENCES cartao(id),
    valor NUMERIC(15,2) NOT NULL,
    motivo VARCHAR(500) NOT NULL,
    status VARCHAR(30) NOT NULL,
    aberta_em TIMESTAMP NOT NULL,
    decidida_em TIMESTAMP,
    resolucao VARCHAR(500),
    CONSTRAINT ck_cartao_contestacao_valor CHECK (valor > 0)
);

CREATE INDEX idx_cartao_contestacao_cartao
    ON cartao_contestacao(cartao_id, status, aberta_em DESC);

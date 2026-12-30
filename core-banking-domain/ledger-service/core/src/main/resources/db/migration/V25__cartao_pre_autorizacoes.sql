-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE TABLE cartao_pre_autorizacao (
    id BIGSERIAL PRIMARY KEY,
    retencao_id UUID NOT NULL UNIQUE,
    cartao_id BIGINT NOT NULL REFERENCES cartao(id),
    chave_rede VARCHAR(100) NOT NULL,
    valor_autorizado NUMERIC(15,2) NOT NULL,
    valor_capturado NUMERIC(15,2) NOT NULL DEFAULT 0,
    status VARCHAR(30) NOT NULL,
    expira_em TIMESTAMP NOT NULL,
    criado_em TIMESTAMP NOT NULL,
    atualizado_em TIMESTAMP NOT NULL,
    versao INTEGER NOT NULL DEFAULT 1,
    CONSTRAINT ck_pre_autorizacao_valores
        CHECK (valor_autorizado > 0 AND valor_capturado >= 0
               AND valor_capturado <= valor_autorizado),
    CONSTRAINT uk_cartao_pre_autorizacao_rede UNIQUE (chave_rede)
);

CREATE TABLE cartao_pre_autorizacao_captura (
    id BIGSERIAL PRIMARY KEY,
    retencao_id BIGINT NOT NULL REFERENCES cartao_pre_autorizacao(id),
    captura_id UUID NOT NULL UNIQUE,
    valor NUMERIC(15,2) NOT NULL,
    transacao_id BIGINT REFERENCES transacao(id),
    capturada_em TIMESTAMP NOT NULL,
    CONSTRAINT ck_pre_autorizacao_captura_valor CHECK (valor > 0)
);

CREATE INDEX idx_cartao_pre_autorizacao_cartao
    ON cartao_pre_autorizacao(cartao_id, status, expira_em);

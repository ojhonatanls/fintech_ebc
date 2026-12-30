-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE TABLE ativo (
    id               BIGSERIAL PRIMARY KEY,
    codigo           VARCHAR(10) NOT NULL UNIQUE, -- Ex: CDB_EBC_120
    nome             VARCHAR(150) NOT NULL,
    tipo             VARCHAR(20) NOT NULL, -- CDB, TESOURO, ACAO
    rentabilidade_anual NUMERIC(5,4) NOT NULL,
    vencimento       DATE,
    status           VARCHAR(20) NOT NULL DEFAULT 'ATIVO'
);

CREATE TABLE carteira (
    id               BIGSERIAL PRIMARY KEY,
    cliente_id       BIGINT NOT NULL REFERENCES cliente(id),
    saldo_total      NUMERIC(15,2) NOT NULL DEFAULT 0
);

CREATE TABLE posicao_investimento (
    id               BIGSERIAL PRIMARY KEY,
    carteira_id      BIGINT NOT NULL REFERENCES carteira(id),
    ativo_id         BIGINT NOT NULL REFERENCES ativo(id),
    quantidade       INT NOT NULL,
    preco_medio      NUMERIC(15,2) NOT NULL,
    valor_atual      NUMERIC(15,2) NOT NULL,
    data_compra      TIMESTAMP DEFAULT NOW()
);

CREATE INDEX idx_posicao_carteira ON posicao_investimento(carteira_id);

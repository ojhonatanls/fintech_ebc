-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE TABLE cliente (
    id            BIGSERIAL PRIMARY KEY,
    nome          VARCHAR(150) NOT NULL,
    cpf           VARCHAR(14)  NOT NULL,
    email         VARCHAR(120),
    data_cadastro TIMESTAMP DEFAULT NOW()
);

CREATE TABLE conta (
    id         BIGSERIAL PRIMARY KEY,
    cliente_id BIGINT NOT NULL REFERENCES cliente(id),
    agencia    VARCHAR(4) NOT NULL DEFAULT '0001',
    numero     VARCHAR(10) NOT NULL,
    saldo      NUMERIC(15,2) NOT NULL DEFAULT 0,
    status     VARCHAR(20) NOT NULL DEFAULT 'ATIVA',
    criado_em  TIMESTAMP DEFAULT NOW()
);

CREATE INDEX idx_conta_numero ON conta(numero);

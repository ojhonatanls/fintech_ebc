-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE TABLE pix_chave (
    id          BIGSERIAL PRIMARY KEY,
    chave_id    UUID NOT NULL UNIQUE,
    cliente_id  BIGINT NOT NULL REFERENCES cliente(id),
    conta_id    BIGINT NOT NULL REFERENCES conta(id),
    tipo        VARCHAR(20) NOT NULL,
    chave_valor VARCHAR(255) NOT NULL,
    dict_owner_id VARCHAR(100) NOT NULL,
    status      VARCHAR(20) NOT NULL,
    criada_em   TIMESTAMP NOT NULL,
    removida_em TIMESTAMP
);

CREATE INDEX idx_pix_chave_cliente_criada
    ON pix_chave (cliente_id, criada_em DESC);

CREATE INDEX idx_pix_chave_conta_status
    ON pix_chave (conta_id, status);

CREATE UNIQUE INDEX uk_pix_chave_ativa_valor
    ON pix_chave (chave_valor)
    WHERE status = 'ATIVA';

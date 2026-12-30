-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE TABLE cartao (
    id               BIGSERIAL PRIMARY KEY,
    cliente_id       BIGINT NOT NULL REFERENCES cliente(id),
    conta_id         BIGINT NOT NULL REFERENCES conta(id),
    numero           VARCHAR(16) NOT NULL,
    cvv              VARCHAR(3) NOT NULL,
    validade         VARCHAR(5) NOT NULL, -- MM/AA
    titular          VARCHAR(150) NOT NULL,
    limite           NUMERIC(15,2) NOT NULL DEFAULT 0,
    saldo_devedor    NUMERIC(15,2) NOT NULL DEFAULT 0,
    status           VARCHAR(20) NOT NULL DEFAULT 'BLOQUEADO',
    tipo             VARCHAR(20) NOT NULL, -- CREDITO, DEBITO
    criado_em        TIMESTAMP DEFAULT NOW()
);

CREATE INDEX idx_cartao_cliente ON cartao(cliente_id);
CREATE INDEX idx_cartao_numero ON cartao(numero);

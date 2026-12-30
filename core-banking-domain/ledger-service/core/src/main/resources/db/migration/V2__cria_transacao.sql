-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE TABLE transacao (
    id               BIGSERIAL PRIMARY KEY,
    conta_origem_id  BIGINT REFERENCES conta(id),
    conta_destino_id BIGINT REFERENCES conta(id),
    valor            NUMERIC(15,2) NOT NULL,
    tipo             VARCHAR(20) NOT NULL,
    status           VARCHAR(20) NOT NULL,
    descricao        VARCHAR(255),
    criado_em        TIMESTAMP DEFAULT NOW()
);

CREATE INDEX idx_transacao_origem ON transacao(conta_origem_id);
CREATE INDEX idx_cliente_cpf ON cliente(cpf);

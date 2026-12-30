-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE TABLE documento_cliente (
    id               BIGSERIAL PRIMARY KEY,
    cliente_id       BIGINT NOT NULL REFERENCES cliente(id),
    tipo             VARCHAR(20) NOT NULL, -- RG, CNH, PASSAPORTE
    numero           VARCHAR(50) NOT NULL,
    data_emissao     DATE,
    orgao_expedidor  VARCHAR(50),
    status_validacao VARCHAR(20) DEFAULT 'PENDENTE', -- PENDENTE, APROVADO, REJEITADO
    data_validacao   TIMESTAMP
);

CREATE TABLE alerta_pld (
    id               BIGSERIAL PRIMARY KEY,
    cliente_id       BIGINT NOT NULL REFERENCES cliente(id),
    transacao_id     BIGINT REFERENCES transacao(id),
    motivo           VARCHAR(255) NOT NULL,
    valor_envolvido  NUMERIC(15,2),
    status           VARCHAR(20) DEFAULT 'ABERTO', -- ABERTO, INVESTIGACAO, FECHADO
    criado_em        TIMESTAMP DEFAULT NOW()
);

CREATE INDEX idx_alerta_cliente ON alerta_pld(cliente_id);

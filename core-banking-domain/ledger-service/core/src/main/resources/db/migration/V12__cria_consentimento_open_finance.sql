-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE TABLE consentimento_open_finance (
    id                  BIGSERIAL PRIMARY KEY,
    consentimento_id    UUID NOT NULL UNIQUE,
    cliente_id          BIGINT NOT NULL REFERENCES cliente(id),
    instituicao_destino VARCHAR(120) NOT NULL,
    escopos             VARCHAR(500) NOT NULL,
    status              VARCHAR(20) NOT NULL,
    data_solicitacao    TIMESTAMP NOT NULL,
    data_expiracao      TIMESTAMP NOT NULL,
    data_revogacao      TIMESTAMP
);

CREATE INDEX idx_open_finance_cliente_data
    ON consentimento_open_finance (cliente_id, data_solicitacao DESC);

CREATE UNIQUE INDEX uk_open_finance_consentimento_ativo
    ON consentimento_open_finance (cliente_id, instituicao_destino)
    WHERE status = 'ATIVO';

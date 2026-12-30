-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE TABLE arquivo_retorno (
    id              BIGSERIAL PRIMARY KEY,
    nome_arquivo    VARCHAR(255) NOT NULL,
    status          VARCHAR(20) NOT NULL,
    total_linhas    INT,
    total_erros     INT,
    processado_em   TIMESTAMP
);

ALTER TABLE transacao ADD COLUMN codigo_barras VARCHAR(100);
ALTER TABLE transacao ADD COLUMN nosso_numero VARCHAR(50);

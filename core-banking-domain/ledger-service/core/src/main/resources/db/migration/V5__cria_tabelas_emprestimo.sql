-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE TABLE emprestimo (
    id               BIGSERIAL PRIMARY KEY,
    cliente_id       BIGINT NOT NULL REFERENCES cliente(id),
    conta_id         BIGINT NOT NULL REFERENCES conta(id),
    valor_solicitado NUMERIC(15,2) NOT NULL,
    valor_aprovado   NUMERIC(15,2),
    taxa_juros       NUMERIC(5,4) NOT NULL, -- Taxa mensal
    parcelas         INT NOT NULL,
    status           VARCHAR(20) NOT NULL DEFAULT 'ANALISE', -- ANALISE, APROVADO, REJEITADO, QUITADO
    data_solicitacao TIMESTAMP DEFAULT NOW(),
    data_aprovacao   TIMESTAMP,
    primeiro_vencimento DATE
);

CREATE TABLE parcela (
    id               BIGSERIAL PRIMARY KEY,
    emprestimo_id    BIGINT NOT NULL REFERENCES emprestimo(id),
    numero_parcela   INT NOT NULL,
    valor            NUMERIC(15,2) NOT NULL,
    data_vencimento  DATE NOT NULL,
    data_pagamento   TIMESTAMP,
    status           VARCHAR(20) NOT NULL DEFAULT 'PENDENTE' -- PENDENTE, PAGO, ATRASADO
);

CREATE INDEX idx_emprestimo_cliente ON emprestimo(cliente_id);
CREATE INDEX idx_parcela_vencimento ON parcela(data_vencimento);

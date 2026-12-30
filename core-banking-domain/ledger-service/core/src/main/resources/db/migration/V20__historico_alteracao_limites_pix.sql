-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE TABLE limite_pix_alteracao (
    id BIGSERIAL PRIMARY KEY,
    conta_id BIGINT NOT NULL REFERENCES conta(id),
    tipo VARCHAR(10) NOT NULL,
    valor_anterior NUMERIC(15, 2) NOT NULL,
    valor_solicitado NUMERIC(15, 2) NOT NULL,
    status VARCHAR(12) NOT NULL,
    solicitado_em TIMESTAMP NOT NULL,
    efetivo_em TIMESTAMP NOT NULL,
    finalizada_em TIMESTAMP,
    CONSTRAINT ck_limite_pix_alteracao_tipo CHECK (tipo IN ('DIARIO', 'NOTURNO')),
    CONSTRAINT ck_limite_pix_alteracao_valores CHECK (
        valor_anterior > 0 AND valor_solicitado > 0
    ),
    CONSTRAINT ck_limite_pix_alteracao_status CHECK (
        status IN ('PENDENTE', 'APLICADA', 'CANCELADA')
    ),
    CONSTRAINT ck_limite_pix_alteracao_finalizacao CHECK (
        (status = 'PENDENTE' AND finalizada_em IS NULL)
        OR (status IN ('APLICADA', 'CANCELADA') AND finalizada_em IS NOT NULL)
    )
);

CREATE INDEX idx_limite_pix_alteracao_conta_historico
    ON limite_pix_alteracao (conta_id, solicitado_em DESC, id DESC);

CREATE INDEX idx_limite_pix_alteracao_pendencia
    ON limite_pix_alteracao (conta_id, tipo, solicitado_em DESC)
    WHERE status = 'PENDENTE';

INSERT INTO limite_pix_alteracao (
    conta_id,
    tipo,
    valor_anterior,
    valor_solicitado,
    status,
    solicitado_em,
    efetivo_em
)
SELECT
    conta_id,
    'DIARIO',
    limite_diario,
    limite_diario_pendente,
    'PENDENTE',
    limite_diario_efetivo_em - INTERVAL '24 hours',
    limite_diario_efetivo_em
FROM limite_pix_configuracao
WHERE limite_diario_pendente IS NOT NULL
UNION ALL
SELECT
    conta_id,
    'NOTURNO',
    limite_noturno,
    limite_noturno_pendente,
    'PENDENTE',
    limite_noturno_efetivo_em - INTERVAL '24 hours',
    limite_noturno_efetivo_em
FROM limite_pix_configuracao
WHERE limite_noturno_pendente IS NOT NULL;

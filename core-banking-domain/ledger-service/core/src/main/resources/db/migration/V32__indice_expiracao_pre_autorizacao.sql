-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE INDEX idx_cartao_pre_autorizacao_expiracao_global
    ON cartao_pre_autorizacao (expira_em, id)
    WHERE status IN ('ABERTA', 'PARCIALMENTE_CAPTURADA');

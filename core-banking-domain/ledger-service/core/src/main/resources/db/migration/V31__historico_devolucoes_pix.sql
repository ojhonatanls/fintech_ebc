-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE INDEX idx_pix_devolucao_cliente_historico
    ON pix_devolucao (
        transacao_original_id,
        cliente_id,
        criado_em DESC,
        id DESC
    );

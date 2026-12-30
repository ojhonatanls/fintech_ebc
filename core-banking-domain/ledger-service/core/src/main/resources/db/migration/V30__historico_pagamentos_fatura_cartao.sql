-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

CREATE INDEX idx_transacao_pagamento_fatura_cartao
    ON transacao (fatura_id, criado_em DESC, id DESC)
    WHERE tipo = 'PAGAMENTO_FATURA_CARTAO'
      AND status = 'CONCLUIDA';

-- Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
-- SPDX-License-Identifier: AGPL-3.0-only

-- Script para reindexação de tabelas críticas
REINDEX TABLE transacao;
REINDEX TABLE cartao_contestacao;
REINDEX INDEX idx_pix_devolucao_cliente_historico;
REINDEX TABLE pix_med_refund_reconciliation;
VACUUM (FULL, ANALYZE) cliente;
VACUUM (ANALYZE) cartao_contestacao;
ANALYZE pix_devolucao;
ANALYZE pix_med_refund_reconciliation;

-- Script para reindexação de tabelas críticas
REINDEX TABLE transacao;
REINDEX TABLE cartao_contestacao;
REINDEX INDEX idx_pix_devolucao_cliente_historico;
VACUUM (FULL, ANALYZE) cliente;
VACUUM (ANALYZE) cartao_contestacao;
ANALYZE pix_devolucao;

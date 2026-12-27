-- Script para reindexação de tabelas críticas
REINDEX TABLE transacao;
REINDEX TABLE cartao_contestacao;
VACUUM (FULL, ANALYZE) cliente;
VACUUM (ANALYZE) cartao_contestacao;

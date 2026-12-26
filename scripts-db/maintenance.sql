-- Script para reindexação de tabelas críticas
REINDEX TABLE transacao;
VACUUM (FULL, ANALYZE) cliente;

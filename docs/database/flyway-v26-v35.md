# Flyway V26–V35

Arquivos em [`core-banking-domain/ledger-service/core/src/main/resources/db/migration`](../../core-banking-domain/ledger-service/core/src/main/resources/db/migration/).
Última versão observada: V35; confira o diretório antes de reservar novo número.
O core usa `ddl-auto: none`.

| Versão | Referência |
| --- | --- |
| V26 | contestação de cartão, valor positivo e chave idempotente |
| V27 | itens de lote PIX/TED, únicos por transação |
| V28 | digest obrigatório do lote, preenchido da outbox |
| V29 | cabeçalho/linhas de reconciliação, contagens, volumes e divergências |
| V30 | índice parcial de pagamentos de fatura concluídos |
| V31 | índice do histórico de devoluções PIX por titular/transação |
| V32 | índice parcial para expiração de pré-autorização |
| V33 | reconciliação PIX MED com digest, volumes e outbox |
| V34 | digest de risco; CARD entra nos itens/linhas de settlement |
| V35 | chave/hash opcionais da evidência PIX MED com constraint acoplada |

V29 exige que variância seja esperado menos observado e restringe
`RECONCILED` a valores/contagens compatíveis. V33 permite contagem esperada
legada nula, mas requer igualdade de volume quando reconciliado. V34/V35 aceitam
ausência para compatibilidade; valores presentes precisam ter forma e trilho/
prefixo corretos.

Para listar arquivos: `find core-banking-domain/ledger-service/core/src/main/resources/db/migration -maxdepth 1 -type f -name 'V*.sql' -print | sort -V`.
Detalhes dos fluxos: [PIX MED](../flows/pix-med-evidence.md) e
[CARD](../flows/card-authorization-settlement.md).

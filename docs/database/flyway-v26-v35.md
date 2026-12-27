# Esquema ledger: Flyway V26–V35

As migrações ficam em
[`core-banking-domain/ledger-service/core/src/main/resources/db/migration`](../../core-banking-domain/ledger-service/core/src/main/resources/db/migration/).
No snapshot deste repositório, a última é V35. V26–V35 não são uma descrição
substituta do SQL: para constraints e nomes de coluna exatos, o arquivo da
migração é a fonte de verdade.

## Execução, inspeção e compatibilidade

O `application.yml` do core habilita Flyway em `classpath:db/migration` e
mantém `spring.jpa.hibernate.ddl-auto: none`. Schema é controlado por migration,
não pelo Hibernate. O datasource lê `DB_URL`, `DB_USERNAME` e `DB_PASSWORD`;
Compose também exige `POSTGRES_PASSWORD`. A conciliação bancária lê
`SETTLEMENT_BANK_HMAC_SECRET`.

Para conferir arquivos e histórico antes de propor uma versão nova:

```bash
find core-banking-domain/ledger-service/core/src/main/resources/db/migration \
  -maxdepth 1 -type f -name 'V*.sql' -print | sort -V
docker compose -f infra/docker-compose.yml exec postgres \
  psql -U ebc -d ebc_core \
  -c 'SELECT version, description, success FROM flyway_schema_history ORDER BY installed_rank;'
mvn -f core-banking-domain/ledger-service/core/pom.xml verify
```

O comando `psql` usa usuário/banco padrão do Compose; substitua pelos valores
configurados na instância se foram sobrescritos. V28 faz backfill com JSON da
outbox e depois define `source_digest NOT NULL`: banco antigo precisa ter um
`sourceDigest` extraível para todas as linhas de lote existentes para que o
`ALTER` conclua. Não edite migration aplicada; Flyway detecta checksum alterado.

## V26: contestação de cartão

[`V26__contestacoes_cartao.sql`](../../core-banking-domain/ledger-service/core/src/main/resources/db/migration/V26__contestacoes_cartao.sql)
cria `cartao_contestacao`.

| Coluna | Tipo | Nulo? | Regras/índices |
| --- | --- | --- | --- |
| `id` | `BIGSERIAL` | não | PK. |
| `contestacao_id` | `UUID` | não | Único. |
| `chave_idempotencia` | `UUID` | não | Único. |
| `transacao_original_id` | `BIGINT` | não | FK `transacao(id)`. |
| `cartao_id` | `BIGINT` | não | FK `cartao(id)`. |
| `valor` | `NUMERIC(15,2)` | não | `ck_cartao_contestacao_valor`: `valor > 0`. |
| `motivo` | `VARCHAR(500)` | não | Sem enum/check SQL nesta migration. |
| `status` | `VARCHAR(30)` | não | Sem check SQL nesta migration. |
| `aberta_em` | `TIMESTAMP` | não | Data/hora sem timezone SQL. |
| `decidida_em` | `TIMESTAMP` | sim | — |
| `resolucao` | `VARCHAR(500)` | sim | — |

Índice `idx_cartao_contestacao_cartao(cartao_id, status, aberta_em DESC)`.

## V27: itens do lote

[`V27__itens_lote_liquidacao.sql`](../../core-banking-domain/ledger-service/core/src/main/resources/db/migration/V27__itens_lote_liquidacao.sql)
cria `ledger_settlement_batch_item`.

| Coluna | Tipo | Nulo? | Regras |
| --- | --- | --- | --- |
| `id` | `BIGSERIAL` | não | PK. |
| `batch_id` | `BIGINT` | não | FK `ledger_settlement_batch(id)`. |
| `transacao_id` | `BIGINT` | não | FK `transacao(id)`. |
| `rail` | `VARCHAR(16)` | não | Inicialmente apenas `PIX` ou `TED`; V34 amplia. |
| `amount` | `NUMERIC(18,2)` | não | `amount > 0`. |
| `settled_at` | `TIMESTAMP` | não | Data/hora local. |
| `status` | `VARCHAR(16)` | não | Default `INCLUSO`; permitido `INCLUSO`, `CONFERIDO`. |

`UNIQUE(batch_id, transacao_id)` impede transação repetida no mesmo batch.
Índice `idx_ledger_settlement_item_transaction(transacao_id, batch_id)`.

## V28: digest obrigatório do lote

[`V28__persistir_digest_lote_liquidacao.sql`](../../core-banking-domain/ledger-service/core/src/main/resources/db/migration/V28__persistir_digest_lote_liquidacao.sql)
altera `ledger_settlement_batch`:

| Coluna | Tipo após migration | Nulo? | Regra |
| --- | --- | --- | --- |
| `source_digest` | `VARCHAR(64)` | não | Backfill de `outbox_event.payload::jsonb ->> 'sourceDigest'` para eventos `LEDGER_SETTLEMENT_BATCH_V1`; `CHECK` exige `^[0-9a-f]{64}$`. |

O `UPDATE` só alcança batches com `outbox_event` correspondente ao tipo
esperado; uma linha sem payload legível deixa o valor nulo e impede o
`SET NOT NULL`. Digest é hexadecimal minúsculo, não base64.

## V29: reconciliação bancária

[`V29__ledger_settlement_reconciliation.sql`](../../core-banking-domain/ledger-service/core/src/main/resources/db/migration/V29__ledger_settlement_reconciliation.sql)
cria resumo `ledger_settlement_reconciliation` e linhas
`ledger_settlement_reconciliation_line`.

### Resumo

| Coluna | Tipo | Nulo? | Regra |
| --- | --- | --- | --- |
| `reconciliation_id` | `UUID` | não | PK. |
| `batch_id` | `BIGINT` | não | FK batch. |
| `submission_id` | `UUID` | não | Único dentro de batch. |
| `input_digest`, `source_digest` | `CHAR(64)` | não | Cada um `^[0-9a-f]{64}$`. |
| `outbox_event_id` | `UUID` | não | Único, FK `outbox_event(id)`. |
| `expected_count`, `observed_count`, `matched_count` | `INTEGER` | não | Esperado > 0; observado/matched >= 0; matched <= ambos. |
| `expected_volume`, `observed_volume`, `matched_volume`, `net_variance` | `NUMERIC(18,2)` | não | Volumes >= 0; variância = esperado - observado; matched <= esperado. |
| `status` | `VARCHAR(16)` | não | `RECONCILED` ou `DIVERGENT`. `RECONCILED` exige contagens iguais, matched = expected, matched volume = expected volume e variância zero. |
| `created_at` | `TIMESTAMP` | não | Instante local. |

Unique `(batch_id, submission_id)`; índice
`idx_settlement_reconciliation_batch_created(batch_id, created_at DESC)`.

### Linhas

| Coluna | Tipo | Nulo? | Regra |
| --- | --- | --- | --- |
| `id` | `BIGSERIAL` | não | PK. |
| `reconciliation_id` | `UUID` | não | FK ao resumo, `ON DELETE CASCADE`. |
| `transacao_id` | `BIGINT` | não | Identificador de negócio; V29 não declara FK para `transacao`. |
| `expected_rail`, `observed_rail` | `VARCHAR(16)` | sim | `expected_rail` acompanha `expected_amount`; rails eram `PIX`/`TED`, V34 inclui `BOLETO`/`CARD`. |
| `expected_amount`, `observed_amount` | `NUMERIC(18,2)` | sim | Esperado e rail são ambos nulos ou válidos; observado nulo se count 0. Valor observado, se presente, >= 0. |
| `observed_count` | `INTEGER` | não | >= 0; zero implica `observed_amount` e `observed_rail` nulos; positivo exige valor. |
| `variance` | `NUMERIC(18,2)` | não | `COALESCE(expected_amount,0) - COALESCE(observed_amount,0)`. |
| `outcome` | `VARCHAR(32)` | não | Um dos seis códigos abaixo, condicionado aos campos. |

Outcomes: `CONFERIDO` exige expected/observed amount e rail, uma observação,
valor e rail iguais; `DUPLICATE_REFERENCE` exige count > 1;
`MISSING_INTERNAL` exige ausência esperada e count > 0; `MISSING_BANK` exige
esperado presente e count 0; `RAIL_MISMATCH` exige rails diferentes em uma
observação; `AMOUNT_MISMATCH` exige rail igual e valores distintos em uma
observação. Unique `(reconciliation_id, transacao_id)` e índice
`idx_settlement_reconciliation_line_outcome(reconciliation_id, outcome, transacao_id)`.

## V30–V32: índices operacionais

| Versão / arquivo | Índice e predicado |
| --- | --- |
| [V30](../../core-banking-domain/ledger-service/core/src/main/resources/db/migration/V30__historico_pagamentos_fatura_cartao.sql) | `idx_transacao_pagamento_fatura_cartao` em `(fatura_id, criado_em DESC, id DESC)` somente para `tipo = 'PAGAMENTO_FATURA_CARTAO' AND status = 'CONCLUIDA'`. |
| [V31](../../core-banking-domain/ledger-service/core/src/main/resources/db/migration/V31__historico_devolucoes_pix.sql) | `idx_pix_devolucao_cliente_historico` em `(transacao_original_id, cliente_id, criado_em DESC, id DESC)`, alinhado à consulta paginada do histórico PIX. |
| [V32](../../core-banking-domain/ledger-service/core/src/main/resources/db/migration/V32__indice_expiracao_pre_autorizacao.sql) | Índice parcial `idx_cartao_pre_autorizacao_expiracao_global` em `(expira_em, id)` quando status é `ABERTA` ou `PARCIALMENTE_CAPTURADA`. Estados finais não entram no índice. |

## V33: resumo de reconciliação PIX MED

[`V33__pix_med_refund_reconciliation.sql`](../../core-banking-domain/ledger-service/core/src/main/resources/db/migration/V33__pix_med_refund_reconciliation.sql)
cria `pix_med_refund_reconciliation`.

| Coluna | Tipo | Nulo? | Regra |
| --- | --- | --- | --- |
| `reconciliation_id` | `UUID` | não | PK. |
| `reference_date` | `DATE` | não | Partição lógica da submissão. |
| `submission_id` | `UUID` | não | Único por `reference_date`. |
| `input_digest`, `source_digest` | `CHAR(64)` | não | Ambos minúsculos, 64 hex. |
| `expected_count` | `INTEGER` | sim | Compatibilidade histórica; se presente >= 0. |
| `observed_count` | `INTEGER` | não | >= 0. |
| `expected_volume`, `observed_volume`, `net_variance` | `NUMERIC(18,2)` | não | Volumes >= 0; variância = expected - observed. |
| `status` | `VARCHAR(16)` | não | `RECONCILED` ou `DIVERGENT`; primeiro exige contagem esperada ausente ou igual, volumes iguais e variância zero. |
| `outbox_event_id` | `UUID` | não | Único, FK `outbox_event(id)`. |
| `created_at` | `TIMESTAMP` | não | Data/hora local. |

Unique `(reference_date, submission_id)`; índice
`idx_pix_med_reconciliation_status_date(status, reference_date DESC, created_at DESC)`.
Não há tabela de linhas/eventos detalhados nesta migration: detalhe de status
fica no objeto JSONL de evidência e no evento de entrada.

## V34: proveniência de risco CARD

[`V34__card_settlement_risk_provenance.sql`](../../core-banking-domain/ledger-service/core/src/main/resources/db/migration/V34__card_settlement_risk_provenance.sql)
adiciona coluna opcional:

| Tabela | Coluna | Tipo/nullabilidade | Constraint |
| --- | --- | --- | --- |
| `transacao` | `risk_assessment_digest` | `VARCHAR(64)`, nullable | Se presente, transação precisa ser `COMPRA_CARTAO_CREDITO` ou `COMPRA_CARTAO_DEBITO` e digest `^[0-9a-f]{64}$`. |
| `cartao_pre_autorizacao_captura` | `risk_assessment_digest` | `VARCHAR(64)`, nullable | Se presente, digest `^[0-9a-f]{64}$`. |
| `ledger_settlement_batch_item` | `risk_assessment_digest` | `VARCHAR(64)`, nullable | Se presente, `rail = 'CARD'` e digest `^[0-9a-f]{64}$`. |
| `ledger_settlement_reconciliation_line` | `risk_assessment_digest` | `VARCHAR(64)`, nullable | Se presente, `expected_rail = 'CARD'` e digest `^[0-9a-f]{64}$`. |

A migração substitui os checks de modalidade dos itens/linhas para incluir
`BOLETO` e `CARD`, sem tornar digest obrigatório. Null mantém compatibilidade
com captura antiga e transações criadas antes de haver avaliação associada.
Ver [fluxo CARD](../flows/card-authorization-settlement.md).

## V35: referência/hash do objeto de evidência PIX

[`V35__pix_med_evidence_reference.sql`](../../core-banking-domain/ledger-service/core/src/main/resources/db/migration/V35__pix_med_evidence_reference.sql)
adiciona ao resumo PIX:

| Coluna | Tipo | Nulo? | Regra |
| --- | --- | --- | --- |
| `evidence_object_key` | `VARCHAR(512)` | sim | Deve começar `settlements/pix-med/reference_date=<reference_date>/batch=`, conter ID `[A-Za-z0-9][A-Za-z0-9._:-]{0,63}` e terminar `/<hash>.jsonl`. |
| `evidence_object_sha256` | `CHAR(64)` | sim | Presente junto com a chave, `^[0-9a-f]{64}$`, e o basename tem de terminar com o mesmo hash. |

`ck_pix_med_reconciliation_evidence_reference` só admite ambos nulos ou ambos
não nulos. A expressão SQL também confere data da partição com
`reference_date`; `right(evidence_object_key, 71)` deve ser
`'/' || evidence_object_sha256 || '.jsonl'`. O SQL não consulta bucket,
conteúdo do objeto ou existência do arquivo: essa validação fica fora do
PostgreSQL. Um hash correto no nome não prova que os bytes ainda estão no
objeto remoto.

## Verificação de regressão

```bash
mvn -f core-banking-domain/ledger-service/core/pom.xml verify
```

`ddl-auto: none` significa que modelagem JPA não corrige drift em ambiente
local. Se startup falhar, confirme primeiro versão/checksum em
`flyway_schema_history`, ordenação SQL e presença das linhas de outbox exigidas
por V28; não aplique edição manual em tabela para “fazer o JPA funcionar”.

Referências de fluxo: [PIX MED](../flows/pix-med-evidence.md),
[CARD](../flows/card-authorization-settlement.md),
[cobertura CI](../operations/ci-coverage.md) e
[stack local](../operations/local-stack.md).

# PIX MED: devolução, histórico e evidência

Esta página descreve três contratos relacionados, mas não intercambiáveis:

1. a devolução financeira síncrona no ledger (`PROCESSANDO` / `CONCLUIDA`);
2. o evento de notificação MED (`ACCEPTED` / `PROCESSING` / `REJECTED` /
   `COMPLETED`) e sua sequência;
3. o arquivo imutável de evidência diária, seu manifesto e a submissão do resumo
   de conciliação ao core.

Fontes principais: [`PixDevolucaoController`](../../core-banking-domain/ledger-service/core/src/main/java/br/com/ebc/core/interfaces/rest/PixDevolucaoController.java),
[`PixDevolucaoService`](../../core-banking-domain/ledger-service/core/src/main/java/br/com/ebc/core/pix/PixDevolucaoService.java),
[`PixMedRefundNotificationOrchestrator`](../../pix-domain/pix-transfer-engine/src/PixMedRefundNotificationOrchestrator.java),
[`data_lake_batch.py`](../../aws-s3/data_lake_batch.py),
[`bacen_regulatory_etl.py`](../../data-pipelines/bacen_regulatory_etl.py) e
[`LedgerSettlementReconciliationService`](../../core-banking-domain/ledger-service/core/src/main/java/br/com/ebc/core/ledger/LedgerSettlementReconciliationService.java).

## 1. API do core e contrato persistido

Controlador em `/pix/devolucoes`:

| Operação | Contrato de entrada | Resultado e limite |
| --- | --- | --- |
| `POST /pix/devolucoes` | `PixDevolucaoRequest` JSON e cabeçalho `Idempotency-Key` convertido em `UUID` | HTTP 200 e `PixDevolucaoResponse`; não há `@ResponseStatus`, o retorno padrão do controller é 200. |
| `GET /pix/devolucoes/{originalEndToEndId}?pagina=0&tamanhoPagina=20` | Principal autenticado como `String`; `pagina` e `tamanhoPagina` são `int` | HTTP 200 e `PixDevolucaoHistorico`; página >= 0 e tamanho de 1 a 100. |

Não há `@Valid` nesses DTOs. A validação ocorre no serviço. Não existe
`@ControllerAdvice` nem `@ExceptionHandler` neste workspace e o controlador
não traduz `BusinessException`: erros de negócio seguem o status padrão do
Spring para exceção não tratada (HTTP 500), não um código de erro HTTP de
domínio. Ausência ou UUID malformado no cabeçalho falha antes da chamada do
serviço durante a resolução dos argumentos e resulta em erro de binding HTTP
400.

### Pedido `PixDevolucaoRequest`

| Campo JSON | Tipo Java / JSON | Obrigatório / nulidade | Regra efetiva e compatibilidade |
| --- | --- | --- | --- |
| `originalEndToEndId` | `String` / string | Obrigatório; nulo rejeitado | `trim()` antes da validação; `[A-Za-z0-9._:-]{1,100}`. Espaço externo é removido; espaço interno é inválido. |
| `refundId` | `String` / string | Obrigatório; nulo rejeitado | Mesma normalização e regex do EndToEndId; chave única persistida, máximo 100 caracteres. |
| `valor` | `BigDecimal` / número JSON | Obrigatório; nulo rejeitado | Estritamente positivo, até duas casas efetivas; normalizado a escala 2 com `UNNECESSARY`, sem arredondar. `0.01` é permitido. A coluna é `NUMERIC(15,2)`; o serviço não testa previamente o limite de precisão da coluna. |
| `motivo` | `RefundReason` / string enum | Obrigatório; nulo rejeitado | `FRAUD` ou `OPERATIONAL_FAILURE`; enum inválido falha na desserialização. |
| `Idempotency-Key` | `UUID` / cabeçalho | Obrigatório | Um mesmo UUID só pode reservar uma devolução. Não há fallback para chave ausente nem geração automática neste endpoint. |

O registro [`PixDevolucao`](../../core-banking-domain/ledger-service/core/src/main/java/br/com/ebc/core/pix/PixDevolucao.java)
espelha a tabela criada em
[`V23`](../../core-banking-domain/ledger-service/core/src/main/resources/db/migration/V23__pix_devolucoes_parciais.sql):

| Coluna | Tipo SQL | Nulo? | Regra |
| --- | --- | --- | --- |
| `id` | `BIGSERIAL` | não | Chave primária. |
| `refund_id` | `VARCHAR(100)` | não | Único; formato de aplicação acima. |
| `transacao_original_id` | `BIGINT` | não | FK para `transacao(id)`. |
| `transacao_devolucao_id` | `BIGINT` | sim | FK e único quando presente. Deve ser nulo em `PROCESSANDO`, preenchido em `CONCLUIDA`, e diferente da transação original. |
| `cliente_id` | `BIGINT` | não | FK para `cliente(id)`; histórico sempre filtrado pelo cliente autenticado. |
| `chave_idempotencia` | `UUID` | não | Único. |
| `fingerprint` | `CHAR(64)` no DDL; `String` com `length=64` no JPA | não | SHA-256 hexadecimal minúsculo do pedido canônico; não há `CHECK` de formato em V23. |
| `valor` | `NUMERIC(15,2)` | não | `CHECK (valor > 0)`. |
| `motivo` | `VARCHAR(30)` | não | `CHECK` para os dois motivos do enum. |
| `status` | `VARCHAR(20)` | não | Default `PROCESSANDO`; `CHECK` em `PROCESSANDO`, `CONCLUIDA`. |
| `criado_em` | `TIMESTAMP` | não | Default `NOW()`; aplicação retorna `LocalDateTime`. |

### Resposta da devolução e do histórico

`PixDevolucaoResponse` contém, em ordem: `originalEndToEndId: String`,
`refundId: String`, `transacaoOriginalId: Long`, `transacaoDevolucaoId: Long`,
`valor: BigDecimal`, `motivo: RefundReason`, `status: RefundStatus` e
`criadaEm: LocalDateTime`. A resposta de `devolver` só é produzida em
`COMPLETED`; o registro persistido usa `CONCLUIDA`. Não se deve converter um
estado no outro sem considerar qual contrato está sendo lido.

`PixDevolucaoHistorico`:

| Campo | Tipo Java | Nulo? | Semântica |
| --- | --- | --- | --- |
| `originalEndToEndId` | `String` | não | Identificador original validado. |
| `transacaoOriginalId` | `Long` | não | PK interna da transação PIX concluída. |
| `valorOriginal`, `valorDevolvido`, `saldoDevolvivel` | `BigDecimal` | não | Escala monetária 2; `saldoDevolvivel = valorOriginal - valorDevolvido`, sem truncar saldo negativo. |
| `excedeValorOriginal` | `boolean` | não | Verdadeiro se o saldo derivado for negativo. O histórico expõe a inconsistência, não a corrige. |
| `totalSolicitacoes` | `long` | não | Contagem total da página do titular, não só devoluções concluídas. |
| `pagina`, `tamanhoPagina` | `int` | não | Valores efetivamente solicitados. |
| `devolucoes` | `List<Devolucao>` | não | Imutável via `List.copyOf`. |

Cada `Devolucao` tem `refundId: String`, `valor: BigDecimal`, `motivo: String`,
`status: String`, `criadaEm: LocalDateTime`, `transacaoDevolucaoId: Long?` e
`lancamentosConciliados: Boolean?`. Em `CONCLUIDA`, `lancamentosConciliados`
fica `false` se transação ou partida dobrada não corresponderem; em estado
pendente fica `null`. O histórico exige que o solicitante seja o titular da
conta que recebeu o PIX original.

### Resposta agregada do BFF

`MobileFeedResponse` é JSON camelCase e agrega contas, extratos e
`pixDevolucoes`. Os records não declaram annotations de nulidade; a validação
das respostas do core acontece no `MobileFeedService`.

| Campo / record | Tipo Java | Nulo? / limite aplicado |
| --- | --- | --- |
| `geradoEm` | `Instant` | Valor atribuído ao montar a resposta. |
| `saldoTotal` | `BigDecimal` | Começa em zero com escala 2; soma de saldos de conta. |
| `contas` | `List<ContaResumo>` | Imutável; elemento conta precisa ter id positivo, número/agência e saldo. |
| `ContaResumo.contaId`, `numero`, `agencia`, `saldo`, `status` | `Long`, `String`, `String`, `BigDecimal`, `String` | Saldo criado a partir de `Double` via `BigDecimal.valueOf(...).setScale(2, HALF_UP)`; nenhum limite de texto do DTO. |
| `ultimasTransacoes` | `List<TransacaoResumo>` | Imutável; no máximo 10. Candidatos sem `id`, `valor` ou `criadoEm` são ignorados. |
| `TransacaoResumo.transacaoId`, `contaId`, `valor`, `tipo`, `descricao`, `criadaEm` | `Long`, `Long`, `BigDecimal`, `String`, `String`, `LocalDateTime` | `tipo`/`descricao` vêm do core; record não aplica validação individual adicional. |
| `pixDevolucoes` | `List<PixDevolucaoResumo>` | Imutável; no máximo 20 devoluções, após deduplicar por refundId. |
| `PixDevolucaoResumo.refundId`, `transacaoOriginalId`, `transacaoDevolucaoId`, `valor`, `status`, `criadaEm` | `String`, `Long`, `Long`, `BigDecimal`, `String`, `LocalDateTime` | RefundId 1–100 chars, valor > 0 com até 2 casas; `CONCLUIDA` exige ID de transação e `PROCESSANDO` exige ID nulo. |

## 2. Atomicidade financeira, replay e bordas

`PixDevolucaoService.devolver` roda em `READ_COMMITTED` e executa, nesta ordem:

1. valida pedido, identifica exatamente um titular por e-mail e carrega uma
   transação original PIX concluída;
2. exige titularidade da conta recebedora original e calcula o fingerprint
   SHA-256 sobre `clienteId`, EndToEndId, refundId, valor `toPlainString()` e
   motivo, unidos por `\n`;
3. reserva `pix_devolucao` como `PROCESSANDO` via
   `INSERT ... ON CONFLICT DO NOTHING`;
4. verifica se uma reserva anterior tem a mesma identidade e fingerprint;
5. valida o total de devoluções concluídas contra o valor original;
6. bloqueia as duas contas pelo ID crescente com `findByIdForUpdate`, exige
   ambas `ATIVA` e saldo suficiente na conta que recebeu o PIX original;
7. grava os saldos, uma transação `PIX_DEVOLUCAO` concluída e dois lançamentos
   (um `DEBITO`, um `CREDITO`) no mesmo escopo transacional;
8. muda a reserva para `CONCLUIDA`, grava a outbox
   `PIX_MED_REFUND_STATUS_V1` e retorna a resposta.

Não há arredondamento silencioso: o valor é normalizado para 2 casas usando
`RoundingMode.UNNECESSARY`. O teste dedicado confirma `0.01` e os dois
lançamentos. Valor acima do saldo devolvível ou saldo insuficiente lança
`BusinessException`; o rollback Spring impede que a reserva, o saldo, a
transação, os lançamentos ou a outbox fiquem como sucesso parcial.

O fingerprint dá semântica ao replay:

| Repetição | Resultado |
| --- | --- |
| Mesma chave UUID/refundId, mesmo titular e mesmos dados, registro concluído | Retorna a devolução já persistida; não cria outra transação nem novos lançamentos. |
| Chave ou refundId reutilizado com fingerprint divergente | Rejeita como uso de chave com outro pedido. |
| Chave e refundId já apontam a reservas diferentes | Rejeita explicitamente a colisão entre as duas identidades. |
| Reserva existente ainda `PROCESSANDO` | Falha com “A devolução com esta chave ainda está sendo processada.”; não espera nem completa a reserva antiga. |
| Evento exato repetido em consumidores MED | O ETL/S3 ignora `sourceDigest` duplicado dentro do lote; o core API usa chave/fingerprint, não o digest do evento, para idempotência financeira. |

Estados da devolução local são apenas `PROCESSANDO -> CONCLUIDA`. O evento da
API é construído como `COMPLETED` depois da gravação financeira; ele não é um
feed dos estados intermediários do provedor MED. O serviço consulta o total
concluído antes de bloquear contas. Devoluções simultâneas com chaves
distintas ainda podem competir na validação do agregado; o lock das contas
serializa saldo, mas não reexecuta explicitamente o cálculo do total original
depois do lock. A suíte não demonstra ausência dessa corrida.

## 3. Evento MED e contrato de payload legado

`PixMedRefundNotificationOrchestrator.RefundNotificationEvent.asMap()` produz:

| Campo | Tipo JSON | Obrigatório / regra |
| --- | --- | --- |
| `schemaVersion` | string | Sempre `"1.0"`. |
| `eventType` | string | Sempre `"PIX_MED_REFUND_STATUS_V1"`. |
| `notificationId` | string | `pix-med-refund:<refundId>`. |
| `recipientId` | string | Não vazio após normalização. |
| `channels` | array de string | Lista sem duplicação no parser S3; normalmente contém `push`, com `email`, `sms` e/ou `webhook` conforme motivo, estado e valor. |
| `priority` | string | `CRITICAL` para fraude, recusa ou valor >= `5000.00`; senão `NORMAL`. |
| `statusSequence` | inteiro | `ACCEPTED=1`, `PROCESSING=2`, `REJECTED=3`, `COMPLETED=3`. No contrato legado pode faltar; leitores Python inferem a sequência do status. |
| `sourceDigest` | string | 64 caracteres `[0-9a-f]`, SHA-256 dos valores canônicos da envelope e payload. |
| `payload.event` | string | `PIX_MED_REFUND_STATUS`. |
| `payload.transactionId` | string | EndToEndId da transação original. |
| `payload.refundId` | string | ID estável da devolução; deve coincidir com o sufixo de `notificationId`. |
| `payload.amount` | string decimal | Positivo, escala exatamente 2 e representação decimal simples nos consumidores. |
| `payload.status` | string enum | `ACCEPTED`, `PROCESSING`, `REJECTED`, `COMPLETED`. |
| `payload.reason` | string enum | `FRAUD` ou `OPERATIONAL_FAILURE`. |
| `payload.protocol` | string ou `null` | Chave é serializada mesmo quando nula. S3 exige, se não nulo, texto sem espaços externos e até 128 caracteres. |
| `payload.processedAt` | string ISO-8601 | Instante com timezone exigido pelos ETLs; o dia de negócio é derivado em `America/Sao_Paulo`. |

O digest é calculado sobre 14 valores em UTF-8, cada um prefixado pelo tamanho
em bytes e `:`, seguido de `\n`; `protocol=null` entra como texto vazio. Alterar
espaços, canal, ordem de canais, status, timestamp ou representação do valor
invalida o digest. `REJECTED` e `COMPLETED` compartilham sequência 3; não podem
ser tratados como dois estados ordenáveis distintos. Para um refund, dois
eventos diferentes na mesma sequência são conflito; estados terminais não têm
transição de saída permitida.

## 4. Construção local do lote de evidência

`prepare_pix_med_evidence_batch(lines, batch_id, reference_date,
expected_source_digest=None)` em
[`data_lake_batch.py`](../../aws-s3/data_lake_batch.py):

* aceita `batch_id` conforme `[A-Za-z0-9][A-Za-z0-9._:-]{0,63}` e data
  calendário ISO exatamente canônica (`YYYY-MM-DD`);
* lê uma linha JSON por evento, ignora linhas em branco e rejeita linha acima
  de 16.384 caracteres ou lote acima de 50.000 eventos;
* exige os campos da envelope e payload descritos acima. Campos extras não são
  removidos do evento, mas não participam da validação semântica do digest;
* deduplica somente digest idêntico; refund com identidade diferente, dois
  eventos distintos na mesma sequência, transição inválida ou sequência
  divergente falham;
* aceita eventos fora de ordem, ordena cada histórico por sequência, valida as
  transições e serializa por `(refundId, statusSequence)`;
* opcionalmente compara `expected_source_digest` com SHA-256 das linhas de
  `sourceDigest` ordenadas e unidas por `\n`;
* serializa JSONL compacto e ordenado por chave, e calcula SHA-256 sobre os
  bytes exatos do arquivo.

O `PixMedEvidenceBatch.manifest()` tem `schemaVersion`, `eventType =
PIX_MED_REFUND_EVIDENCE_BATCH_V1`, `batch_id`, `reference_date`,
`statusEventCount`, `refundCount`, `retentionScope =
PIX_MED_CASE_EVIDENCE`, `sourceDigest`, `objectSha256` e `objectKey`. A chave
é:

```text
settlements/pix-med/reference_date=YYYY-MM-DD/batch=<batch_id>/<objectSha256>.jsonl
```

O CLI grava arquivo JSONL e `<objectKey>.manifest.json` no disco local; esse
código não chama S3 nem configura retenção remota. Comando real:

```bash
python3 aws-s3/data_lake_batch.py \
  --event-family pix-med \
  --batch-id MED-2026-12-27 \
  --reference-date 2026-12-27 \
  --output-dir /tmp/ebc-pix-med \
  /caminho/med-events.jsonl
```

Substitua o arquivo de entrada por um JSONL com eventos assinados pelo digest
canônico. A data acima é somente exemplo de formato; o parser valida o dia local
de cada evento contra `reference-date`.

`BacenRegulatoryETL.build_report_from_settlement_events` valida novamente
envelope, digest, identidade, sequência e monotonicidade. Só acrescenta uma
linha regulatória reversa PIX para o último status `COMPLETED` ocorrido na data
de referência. Um manifesto opcional deve conter o tipo e escopo de evidência
esperados, mesma data, `statusEventCount` inteiro >= 1, chave dentro da
partição e hash minúsculo de 64 caracteres cujo sufixo é `/<hash>.jsonl`.
O relatório JSON inclui `evidenceObjectKey` e `evidenceObjectSha256` somente se
a referência completa for fornecida.

### Manifesto de evidência e relatório BACEN

| Campo do manifesto | Tipo JSON | Nulo? / formato |
| --- | --- | --- |
| `schemaVersion` | string | `"1.0"`. |
| `eventType` | string | `"PIX_MED_REFUND_EVIDENCE_BATCH_V1"`. |
| `batch_id` | string | Obrigatório; regex do batch ID, até 64 caracteres. |
| `reference_date` | string | Obrigatório; ISO `YYYY-MM-DD` canônico. |
| `statusEventCount` | inteiro | Obrigatório; 1–50.000 (eventos deduplicados). |
| `refundCount` | inteiro | Obrigatório; número de refund IDs distintos, >= 1 e <= `statusEventCount`. |
| `retentionScope` | string | `"PIX_MED_CASE_EVIDENCE"`. |
| `sourceDigest`, `objectSha256` | string | Obrigatórios; SHA-256 minúsculo de 64 hex. O primeiro cobre a sequência de digests; o segundo cobre bytes do JSONL. |
| `objectKey` | string | Obrigatório; caminho particionado pela data e batch ID, com basename igual a `objectSha256.jsonl`. |

`BacenReport.as_dict()` serializa o seguinte contrato JSON:

| Campo | Tipo JSON | Nulo? / observação |
| --- | --- | --- |
| `schemaVersion` | string | `"1.0"`. |
| `institutionCode` | string | Valor recebido pelo `build_report`; não há regex no método de evidência. |
| `referenceDate` | string | Data calendário ISO. |
| `generatedAt` | string | `generated_at` convertido para UTC e serializado ISO-8601. |
| `transactionCount`, `settledCount`, `reversedCount`, `riskAssessmentCount` | inteiro | Contagens agregadas. |
| `settledVolume`, `reversedVolume` | string decimal | Formatação de saída com duas casas. |
| `sourceDigest`, `reportDigest` | string | SHA-256 minúsculo de 64 hex; o segundo resume JSON canônico sem `reportDigest`. |
| `riskAssessmentDigest` | string ou `null` | Agregado de risco; campo pode ser nulo em dados antigos. |
| `rails` | array de objetos | Por rail: `rail`, `transactionCount`, `settledCount`, `settledVolume`, `reversedVolume`, `reversedCount`. |
| `evidenceObjectKey`, `evidenceObjectSha256` | strings opcionais | Ambos aparecem somente quando o manifesto passou validação. |

Relatório CSV mantém a mesma informação; colunas de evidência só são anexadas
quando o manifesto é fornecido. `reportDigest` usa serialização JSON ordenada,
compacta, UTF-8, `ensure_ascii=False` e `allow_nan=False`.

## 5. Submissão de conciliação PIX MED ao core

Rota `POST /ledger/pix-med-refund-reconciliations`, cabeçalho obrigatório
`X-Pix-Med-Signature`, DTO
[`PixMedRefundReconciliationRequest`](../../core-banking-domain/ledger-service/core/src/main/java/br/com/ebc/core/ledger/PixMedRefundReconciliationRequest.java):
sucesso retorna HTTP 200. Cabeçalho ausente falha no binding Spring (400);
`BusinessException` de validação/assinatura não tem handler de domínio e segue
o status padrão de exceção não tratada (500).

| Campo | Tipo Java / JSON | Nulo? | Regra |
| --- | --- | --- | --- |
| `submissionId` | `UUID` | não | Idempotência no escopo de `referenceDate`. |
| `referenceDate` | `LocalDate` / data ISO | não | Participa da chave da evidência e canonicalização HMAC. |
| `expectedCount` | `Integer` | sim | Se fornecido, >= 0; `null` preserva contratos de worker antigo. |
| `observedCount` | `int` | não | >= 0. |
| `expectedVolume`, `observedVolume` | `BigDecimal` | não | Não nulos, >= 0, escala <= 2, precisão <= 18; sem arredondamento. |
| `sourceDigest`, `inputDigest` | `String` | não | 64 hex minúsculos; `inputDigest` é recalculado pelo core. |
| `evidenceObjectKey` | `String` | sim | Ausente apenas junto com o hash; caminho deve ficar na partição/data e conter batch ID válido. |
| `evidenceObjectSha256` | `String` | sim | Ausente apenas junto com a chave; 64 hex minúsculos e deve coincidir com o nome do objeto. |

Construtor legado de 8 argumentos deixa os dois campos de evidência como
`null`. O core aceita ambos ausentes; rejeita um só presente. `inputDigest` é
SHA-256 de `referenceDate`, `submissionId`, `expectedCount` (string vazia se
null), contagem observada, volumes com escala 2, `sourceDigest` e, se houver
evidência, chave e hash, unidos por `\n`. O HMAC-SHA256 esperado cobre:

```text
POST\n<referenceDate>\n<submissionId>\n<inputDigest>
```

A chave vem de `SETTLEMENT_BANK_HMAC_SECRET` e precisa ter pelo menos 32 bytes
UTF-8. O status é `RECONCILED` somente se contagem esperada for nula ou igual à
observada e a variância de volume for zero; caso contrário é `DIVERGENT`.
Variância é `expectedVolume - observedVolume`. A tabela e a outbox são gravadas
no mesmo método transacional; evento de saída:
`PIX_MED_REFUND_RECONCILIATION_V1`, com a resposta dentro de
`reconciliation`.

Resposta `PixMedRefundReconciliationRequest.Response` contém
`reconciliationId: UUID`, `submissionId: UUID`, `referenceDate: LocalDate`,
`expectedCount: Integer?`, `observedCount: int`, `expectedVolume: BigDecimal`,
`observedVolume: BigDecimal`, `netVariance: BigDecimal`, `sourceDigest: String`,
`inputDigest: String`, `status: String`, `reconciled: boolean`,
`evidenceObjectKey: String?` e `evidenceObjectSha256: String?`. O construtor
legado de 12 campos define evidência como nula. Volumes e variância são
retornados com escala 2; `status` é `RECONCILED` ou `DIVERGENT`.

Repetir `submissionId + referenceDate` com o mesmo `inputDigest` retorna o
resultado persistido sem novo evento. Reusar a chave com outro digest falha.
Falha de assinatura acontece antes da leitura/escrita do resultado.

## 6. Erros e diagnóstico

| Erro observável | Causa provável | Onde verificar | Reprodução/validação |
| --- | --- | --- | --- |
| `A solicitação de devolução PIX é obrigatória.` / `O cabeçalho Idempotency-Key é obrigatório.` | DTO ou chave ausente na chamada direta ao serviço; o cabeçalho HTTP ausente falha no binding do controlador. | `PixDevolucaoService.validarSolicitacao`, request e controller. | `mvn -f core-banking-domain/ledger-service/core/pom.xml -Dtest=PixDevolucaoServiceTest test -DargLine=-Dnet.bytebuddy.experimental=true` |
| `O valor da devolução deve ser positivo e ter no máximo duas casas decimais.` | Nulo, zero/negativo ou escala monetária maior que 2. | `valorPositivo`; coluna `pix_devolucao.valor`. | Mesmo teste; método `validaCamposFinanceirosAntesDeConsultarEstadoPersistido`. |
| `O valor da devolução excede o saldo devolvível da transação original.` | Pedido excede valor original menos devoluções concluídas. | `prepararComando`, `PixMedRefundProcessor.prepare`, query `totalConcluidoPorTransacaoOriginal`. | Método `rejeitaValorAcimaDoSaldoDevolvivelSemAlterarContas`. |
| `Saldo insuficiente na conta recebedora original para a devolução.` | Saldo corrente menor que o valor solicitado. | `PixDevolucaoService.devolver`; saldos e lançamentos em PostgreSQL. | Método `rejeitaDevolucaoQuandoSaldoDoRecebedorOriginalEInsuficiente`. |
| `A chave idempotente ou o refundId já foi usado com outro pedido.` | Replay altera um campo coberto pelo fingerprint. | `PixDevolucaoIdempotenciaService.reservar`; uniques de `refund_id` e `chave_idempotencia`. | Método `repeticaoIdempotenteRetornaDevolucaoPersistidaSemNovoLancamento`; comparar o pedido persistido com o retry. |
| `PIX_REC_204` | `refundId` duplicado na paginação com conteúdo divergente. | `MobileFeedService.carregarHistoricoDevolucoes`; mesmo ID na resposta do core. | `mvn -f bff-mobile/pom.xml -Dtest=MobileFeedServiceTest test`. |
| `PIX_REC_205` / `PIX_REC_206` / `PIX_REC_207` / `PIX_REC_208` | Página ou tamanho divergente, contagem inválida ou página acima de dez itens. | `MobileFeedService.carregarHistoricoDevolucoes`; `pagina`, `tamanhoPagina`, `totalSolicitacoes`. | `mvn -f bff-mobile/pom.xml -Dtest=MobileFeedServiceTest test`; caso `rejeitaPaginaQueNaoRespeitaOTamanhoSolicitado`. |
| `PIX_REC_209` / `PIX_REC_210` / `PIX_REC_211` | Resumo não conserva valor original, precisão > 2/18, valor original inválido. | `validarResumoHistorico`, `validarValorHistorico`. | Casos `rejeitaHistoricoCujoResumoNaoConservaValorOriginal` e `rejeitaHistoricoDeDevolucaoComValorSemCentavosValidos`. |
| `PIX_REC_212` / `PIX_REC_213` | Histórico atribuído a outra transação ou página intermediária vazia apesar do total. | resposta do core e loop de paginação no BFF. | `mvn -f bff-mobile/pom.xml -Dtest=MobileFeedServiceTest test`. |
| `Line N: PIX MED history conflicts at the same sequence` / `PIX MED status history is not monotonic` | Duas ocorrências diferentes em sequência igual (inclui terminais 3) ou transição retroativa. | parser S3 e ETL; digest, refundId, `statusSequence`. | `python3 -m unittest discover -s aws-s3` e `python3 -m unittest discover -s data-pipelines`. |
| `Batch sourceDigest mismatch` / `sourceDigest mismatch` | Digest de origem não bate com eventos canonizados ou a sequência do lote. | `prepare_pix_med_evidence_batch`; origem do JSONL e manifesto. | Reexecutar os dois comandos unittest; conferir bytes e digest, sem reformatar JSON de entrada após assinatura. |
| `Referencia de evidencia PIX MED invalida` / `Objeto de evidencia PIX MED fora da particao` | Chave e hash faltando aos pares, hash inválido ou chave fora de `reference_date`/`batch`. | `validatePixMedEvidenceReference`; constraint V35. | `mvn -f core-banking-domain/ledger-service/core/pom.xml -Dtest=LedgerSettlementReconciliationServiceTest test -DargLine=-Dnet.bytebuddy.experimental=true`; caso `persistsEvidenceObjectAndBindsItToSubmissionDigest`. |
| `A chave HMAC ... nao esta configurada` / `... ao menos 32 bytes` / `Assinatura bancaria invalida` | Variável ausente/curta ou assinatura não é hex minúsculo de 64 bytes/valor incorreto. | `SETTLEMENT_BANK_HMAC_SECRET`; `verifySignature`; header `X-Pix-Med-Signature`. | Mesmo teste core; casos `rejects...Signature` no teste de reconciliação e `persistsOneCentMedReconciliationAndPublishesItsOutboxEvent`. |

O BFF solicita até duas páginas de 10 por transação, percorre no máximo 20
transações recentes e exibe até 20 devoluções no feed. Uma página curta ou uma
página vazia encerra a busca. O serviço não configura timeout próprio no
`RestClient`; falhas HTTP/conexão são propagadas pelo cliente Spring. Saldo de
conta recebido como `Double` é convertido com `BigDecimal.valueOf` e
`HALF_UP`; os valores de devolução `BigDecimal` são exigidos em escala exata,
sem arredondamento.

## 7. Testes, limites locais e referências

```bash
mvn -f core-banking-domain/ledger-service/core/pom.xml \
  -Dtest=PixDevolucaoServiceTest,LedgerSettlementReconciliationServiceTest \
  test -DargLine=-Dnet.bytebuddy.experimental=true
mvn -f bff-mobile/pom.xml -Dtest=MobileFeedServiceTest test
python3 -m unittest discover -s aws-s3
python3 -m unittest discover -s data-pipelines
```

Testes de invariantes relevantes: `conservaUmCentavoNaDevolucaoEEmSeusLancamentosDePartidaDobrada`,
`repeticaoIdempotenteRetornaDevolucaoPersistidaSemNovoLancamento`,
`persistsOneCentMedReconciliationAndPublishesItsOutboxEvent`,
`retriesTheSameMedSubmissionWithoutCreatingAnotherOutboxEvent`,
`aceitaResumoNuloDeContratoAntigoComCamposExtras` e
`buscaSegundaPaginaDeduplicaReentregaEOrdenaPorData`.

O CLI S3 apenas grava localmente. A chamada real de S3, política de retenção,
permissões AWS e publicação no bucket não são provadas por esses testes. O core
local depende de PostgreSQL/Flyway; o segredo HMAC vazio do perfil padrão torna
reconciliação fail-closed. A suíte unitária não demonstra races distribuídas
entre devoluções diferentes, queda do processo entre commit financeiro e
entrega Kafka, nem timeouts do provedor MED.

Referências adjacentes: [V26–V35](../database/flyway-v26-v35.md),
[stack local](../operations/local-stack.md),
[feed móvel](../api/mobile-feed-pagination.md) e
[cobertura de CI](../operations/ci-coverage.md).

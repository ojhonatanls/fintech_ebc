# Cartões: decisão de risco, captura e liquidação

Há dois fluxos de cartão que se conectam por contratos, mas não são uma única
transação distribuída:

* `credit-card-domain` valida avaliação remota, risco local e resposta do
  adapter Mastercard; publica analytics através de `EventTransport`, sem
  persistir a autorização no ledger.
* `core-banking-domain` persiste pré-autorização/captura, partidas contábeis,
  batch diário, reconciliação bancária e outbox. A captura pode levar
  `riskAssessmentDigest` para transação, item de liquidação e linha conciliada.

Um analytics de autorização aprovado não é prova de captura nem de liquidação.
Fontes: [`CardRiskAuthorizationOrchestrator`](../../credit-card-domain/authorization-engine/src/CardRiskAuthorizationOrchestrator.java),
[`CardAuthorizationAnalyticsPublisher`](../../credit-card-domain/authorization-engine/src/CardAuthorizationAnalyticsPublisher.java),
[`CartaoPreAutorizacaoService`](../../core-banking-domain/ledger-service/core/src/main/java/br/com/ebc/core/cartao/CartaoPreAutorizacaoService.java),
[`LedgerSettlementBatchService`](../../core-banking-domain/ledger-service/core/src/main/java/br/com/ebc/core/ledger/LedgerSettlementBatchService.java)
e [`LedgerSettlementReconciliationService`](../../core-banking-domain/ledger-service/core/src/main/java/br/com/ebc/core/ledger/LedgerSettlementReconciliationService.java).

## 1. Contrato da decisão de autorização

`CardAuthorizationService.authorize(RiskAuthorizationRequest,
RiskAssessmentContract)` é API Java, não endpoint HTTP. O overload legado
`authorize(AuthorizationRequest)` avalia risco local e rede, mas não produz o
resultado estendido nem analytics. O overload estendido passa primeiro pelo
contrato remoto e motor local; só chama `MastercardGateway` se ambos aprovarem.

### Pedido e avaliação remota

| Campo | Tipo Java / forma serializada | Obrigatório / nulo | Limites e compatibilidade |
| --- | --- | --- | --- |
| `RiskAuthorizationRequest.transactionId` | `String` | obrigatório, não branco | O vínculo é comparado após `trim`; resultado usa versão aparada. |
| `cardToken` | `String` | obrigatório, não branco | Gateway aceita até 128 caracteres; não é publicado no evento analytics. |
| `amount` | `BigDecimal` | obrigatório | > 0 e escala efetiva <= 2; `UNNECESSARY`, sem arredondamento. O serializer analytics usa string decimal com 2 casas. |
| `merchantCategory` | `String` | obrigatório | Motor local e analytics exigem exatamente quatro dígitos (`\\d{4}`). |
| `RiskAssessmentContract.transactionId` | `String` | obrigatório, não branco | Deve corresponder ao pedido após `trim`. |
| `decision` | enum/string | obrigatório | `APPROVE`, `REVIEW` ou `DECLINE`. `fromMap` lê string exata. |
| `score` | `int` / número JSON inteiro | obrigatório | Intervalo 0–1000; tipo fracionário, fora de `int` ou fora da faixa rejeitado. Valor de saída convertido para `BigDecimal` em escala 3 (`score / 1000`). |
| `reason` | `String` | obrigatório, não branco | Para `APPROVE`: `CLEAR`; `REVIEW`: `FRAUD_REVIEW` ou `AML_ALERT`; `DECLINE`: `FRAUD_DECLINE` ou `RESTRICTED_PARTY`. |
| `factors`, `alertTypes` | listas de strings | obrigatórias; não nulas | Cada elemento não vazio; sem duplicatas semânticas. Alertas exigem fator correspondente `AML_<alert>` e fator AML exige alerta correspondente. O contrato Java não fixa comprimento; publisher analytics limita lista a 64 e cada texto a 128. |
| `requiresManualReview` | `boolean` | obrigatório | Deve coincidir com a decisão: true para `REVIEW`; false para aprovações/recusas. |
| `assessmentDigest` | `String` opcional | nulo permitido | Quando presente, exatamente `[0-9a-f]{64}`. Campo legado ausente ou nulo é aceito. |
| `assessmentAmount` | `BigDecimal` opcional | nulo permitido | Quando presente, positivo e até duas casas; se presente deve ser numericamente igual ao valor do pedido. `fromMap` aceita string ou número e ignora chaves desconhecidas. |
| `schemaVersion` em `fromMap` | string opcional | ausente ou nulo permitido | Se presente, deve ser `"1.0"`; valor divergente rejeitado. |

Os construtores de 7 e 8 campos de `RiskAssessmentContract` preservam produtores
antigos sem digest e sem valor associado, respectivamente. Contratos antigos
não ganham um digest sintético.

`AuthorizationResult` é record Java (não endpoint REST):

| Campo | Tipo Java | Nulo? / regra |
| --- | --- | --- |
| `transactionId` | `String` | Obrigatório; aparado pelo orquestrador. |
| `outcome` | `AuthorizationOutcome` | Obrigatório; `AUTHORIZED`, `MANUAL_REVIEW`, `DECLINED`. |
| `reason` | `String` | Obrigatório; motivo final local/remoto/rede. |
| `authorizationCode` | `String` | Nulo para revisão/recusa; preenchido para aprovação. |
| `riskScore` | `BigDecimal` | Obrigatório; máximo entre score remoto e local, entre 0 e 1. |
| `riskDecision`, `riskReason` | enum `RiskDecision`, `String` | Obrigatórios; refletem avaliação remota. |
| `riskFactors`, `alertTypes` | `List<String>` | Obrigatórias e imutáveis no record. |
| `transitions` | `List<AuthorizationTransition>` | Obrigatória, não vazia; cada transição tem `from`, `to`, `reason`, `occurredAt: Instant`. |
| `riskAssessmentDigest` | `String` | Opcional para compatibilidade; quando presente, 64 hex minúsculos. |

### Estágios permitidos

| Origem | Próximo estágio permitido | Condição/efeito |
| --- | --- | --- |
| `RECEIVED` | `CONTRACT_VALIDATED` | Pedido e avaliação coerentes. |
| `CONTRACT_VALIDATED` | `RISK_DECLINED` | Risco remoto `DECLINE`; termina sem motor local ou rede. |
| `CONTRACT_VALIDATED` | `RISK_REVIEW` | Decisão `REVIEW`; termina sem rede. |
| `CONTRACT_VALIDATED` | `RISK_APPROVED` | `APPROVE` coerente (score < 300, razão `CLEAR`, sem alertas). |
| `RISK_APPROVED` | `LOCAL_DECLINED` | Motor local recusa; rede não chamada. Score final é o máximo remoto/local. |
| `RISK_APPROVED` | `LOCAL_APPROVED` | Motor local aprova. |
| `LOCAL_APPROVED` | `NETWORK_PENDING` | Pedido síncrono enviado ao adapter. |
| `NETWORK_PENDING` | `NETWORK_DECLINED` | Rede retorna recusa; código da rede vira `reason`. |
| `NETWORK_PENDING` | `AUTHORIZED` | Rede aprova e retorna authorization code não branco. |

Não há retry, timeout, deduplicação nem persistência de decisão no
`CardRiskAuthorizationOrchestrator`. Falha de transporte propaga ao chamador.
Se a rede aprova sem código, falha com
`A rede aprovou a transação sem código de autorização.`; a aplicação não
transforma a ambiguidade em recusa. Os testes cobrem o caminho de decisão, não
uma resposta desconhecida após timeout.

O motor local recusa token vazio, valor inválido/mais de 2 casas, MCC inválido
e MCC `6011`. Para MCC regular, valor `> 10000.00` recebe score `0.75` e é
recusado pelo limiar local `0.70`; `10000.00` usa risco base `0.10`.
O adapter rejeita token acima de 128 e escala monetária incompatível.

## 2. Evento analytics de autorização

`authorizeAndPublishAnalytics` primeiro conclui a decisão e depois chama
`CardAuthorizationAnalyticsPublisher.publish`. Falha do transporte é
propagada após a decisão; o publisher não faz rollback nem persiste autorização.

| Campo do evento | Tipo JSON | Obrigatório / limite |
| --- | --- | --- |
| `schemaVersion`, `eventType` | strings | `"1.0"` e `"CARD_AUTHORIZATION_DECIDED"`. |
| `eventId`, `transactionId`, `occurredAt` | strings | Não vazios, máximo 256 caracteres; instante UTC de `Clock` como ISO-8601. O `transactionId` pedido deve ser igual ao do resultado. |
| `amount` | string decimal | Positivo, escala 2 exata, sem arredondamento. |
| `currency` | string | Sempre `BRL`. |
| `merchantCategory` | string | Exatamente quatro dígitos. |
| `decision` | string enum | `AUTHORIZED`, `MANUAL_REVIEW`, `DECLINED`. |
| `reason` | string | Não vazio, máximo 256 caracteres e sem espaços externos. |
| `riskDecision` | string enum | `APPROVE`, `REVIEW`, `DECLINE`. |
| `riskScore` | string decimal | De 0 a 1 inclusive, sem notação científica canonicalizada. |
| `requiresManualReview` | boolean | Obrigatório e consistente com o resultado. |
| `finalStage` | string | Último estágio da trilha; deve concordar com o outcome. |
| `stagePath` | array de strings | Pelo menos 2; texto não vazio, <=128 por item e <=64 itens. |
| `riskFactors`, `alertTypes` | arrays de strings | <=64 itens; cada item <=128, não vazio e sem espaços externos. |
| `riskAssessmentDigest` | string | Opcional; incluído apenas se avaliação remota trouxe o digest; padrão `[0-9a-f]{64}` já validado pelo contrato. |
| `sourceDigest` | string | SHA-256 da ordem de campos/listas do publisher; lista prefixada por contagem e texto UTF-8 prefixado por tamanho em bytes. |

O payload nunca inclui `cardToken` nem `authorizationCode`. O digest do evento
inclui `riskAssessmentDigest` apenas quando presente; por isso ausência legada
não equivale a campo com conteúdo vazio. A chave de proveniência recebida é
`assessmentDigest`; no evento passa a se chamar `riskAssessmentDigest`.

## 3. Captura persistida e propagação do digest

No core, o caminho relacionado é `POST
/cartoes/{cartaoId}/pre-autorizacoes/{retencaoId}/capturas`. O sucesso retorna
HTTP 200 com `CartaoPreAutorizacaoCaptura`; não chama o orquestrador remoto de
risco. Não há tratamento local para `BusinessException` e não existe
`@ControllerAdvice` neste workspace: falhas de negócio não recebem um status
de erro de domínio e seguem o tratamento padrão Spring (500). Falha de binding
de cabeçalho/caminho pode ocorrer antes do método.
`CartaoCapturaRequest`:

| Campo | Tipo | Nulo? | Regra |
| --- | --- | --- | --- |
| `valor` | `BigDecimal` | não | Positivo, monetário em escala 2 sem arredondamento. |
| `capturaId` | `UUID` | não | Chave de replay da captura. |
| `riskAssessmentDigest` | `String` | sim | Campo legado opcional; se presente `[0-9a-f]{64}`. Construtor de 2 argumentos preserva payloads/callers antigos. |

O core permite pré-autorização em cartão `ATIVO` e `CREDITO`, reserva limite,
e guarda estado de retenção `ABERTA`, `PARCIALMENTE_CAPTURADA`, `CAPTURADA`,
`CANCELADA` ou `EXPIRADA`. Captura somente é permitida antes de `expiraEm`;
não pode ultrapassar valor restante. Captura parcial deixa o hold aberto para
novas capturas. Replay do mesmo `capturaId` retorna o registro se retenção,
valor e digest forem iguais; divergência lança
`Chave de captura ja utilizada em outra operacao`.

Cada captura grava `transacao` concluída de tipo
`COMPRA_CARTAO_CREDITO`, copia o digest para a transação e
`cartao_pre_autorizacao_captura`, registra débito/crédito de contas contábeis
`CARTAO_A_RECEBER` / `EMISSORES_CARTAO_A_PAGAR` e enfileira
`COMPRA_CARTAO_CAPTURADA`. O parâmetro de rota `cartaoId` não é encaminhado ao
método `capturar`; a associação é verificada pelo cartão da própria retenção.

## 4. Batch diário e linha de conciliação CARD

`LedgerSettlementBatchService.publicarLoteDoDiaAnterior` roda às `00:10`
(`America/Sao_Paulo`) para a data civil anterior. `processarData`:

1. retorna batch já existente para a data sem publicar outro evento;
2. seleciona transações concluídas PIX, transferência e compras de cartão no
   intervalo local `[00:00, próximo 00:00)`;
3. exige exatamente dois lançamentos equilibrados por transação: cada lado
   igual ao valor da transação;
4. para crédito, confere contas contábeis distintas e sem `contaId`; para
   débito, confere conta de origem e contrapartida contábil;
5. gera batch `EBC-SETTLE-YYYYMMDD`, escreve evento na outbox, registro e itens
   relacionais, copiando o digest de risco.

Lote vazio não é criado. Não há emissão automática fora do dia anterior nesta
rotina. `LedgerSettlementEventPublisher` aceita até 50.000 entradas, IDs de
lote `[A-Za-z0-9][A-Za-z0-9._:-]{0,63}`, ID de transação decimal positivo
compatível com `Long`, valor positivo e precisão 2. Modalidades são `PIX`,
`TED`, `BOLETO`, `CARD`; digest é permitido somente para `CARD` e deve ser
`[0-9a-f]{64}`.

O evento `LEDGER_SETTLEMENT_BATCH_V1` tem `schemaVersion`, `eventType`,
`batch_id`, `reference_date`, `transactionCount`, `settledVolume`,
`sourceDigest`, `rails[]` e `transactions[]`. Cada transação usa as chaves
`transaction_id`, `rail`, `amount`, `settled_at` e, se disponível,
`risk_assessment_digest` (snake_case). Valores são strings monetárias com duas
casas; digest da linha acrescenta `|risk:<digest>` à forma canônica antes do
SHA-256. Campos de digest nulos são aceitos para transações antigas. O volume
de lote é soma exata, sem arredondamento.

Campos do envelope `LEDGER_SETTLEMENT_BATCH_V1`:

| Campo | Tipo JSON | Nulo? / regra |
| --- | --- | --- |
| `schemaVersion`, `eventType` | strings | `"1.0"` e `"LEDGER_SETTLEMENT_BATCH_V1"`. |
| `batch_id` | string | `[A-Za-z0-9][A-Za-z0-9._:-]{0,63}`. |
| `reference_date` | string | Data ISO local `YYYY-MM-DD`. |
| `transactionCount` | inteiro | Quantidade de transações, 1–50.000. |
| `settledVolume` | string decimal | Soma de todas as linhas em escala 2. |
| `sourceDigest` | string | SHA-256 de linhas canônicas ordenadas por ID; hex minúsculo de 64. |
| `rails` | array | Cada resumo tem `rail: String`, `transactionCount: int`, `settledVolume: string decimal`. |
| `transactions` | array | Cada linha tem `transaction_id: String`, `rail: String`, `amount: string decimal`, `settled_at: string LocalDateTime`; `risk_assessment_digest: String?` apenas quando disponível. |

O ETL BACEN entende esse envelope e essa chave snake_case. O CLI
[`aws-s3/data_lake_batch.py`](../../aws-s3/data_lake_batch.py) é outro contrato:
entrada flat `LEDGER_SETTLEMENT_V1` em JSONL e digest opcional camelCase
`riskAssessmentDigest`; ele não recebe diretamente o envelope de batch do
core. A conversão não está neste publisher. Não misture os dois formatos ao
montar a amostra de entrada.

### Endpoint bancário para conciliação

| Operação | Rota | Cabeçalho e DTO |
| --- | --- | --- |
| Criar/conferir | `POST /ledger/settlement-batches/{batchId}/reconciliations` | `X-Settlement-Signature`; `{ "submissionId": "UUID", "entries": [{ "transactionId": 1, "rail": "CARD", "amount": 123.45 }] }`. |
| Recuperar por ID | `GET /ledger/settlement-batches/{batchId}/reconciliations/{reconciliationId}` | Assina `GET\n<batchId>\n<reconciliationId>`. |
| Recuperar por submissão | `GET /ledger/settlement-batches/{batchId}/reconciliations/submissions/{submissionId}` | Assina `GET\n<batchId>\n<submissionId>`. |

`SettlementReconciliationRequest.submissionId` é `UUID` e `entries` é lista.
Cada `SettlementBankEntry` tem `transactionId: Long`, `rail: String` e
`amount: BigDecimal`; não há `@Valid` no controller. A normalização exige ID
positivo, modalidade `PIX`, `TED` ou `CARD`, valor >= 0, escala <= 2 e precisão
<= 18. `BOLETO` existe no batch publisher, mas não é aceito pelo reconciliador
bancário. O `inputDigest` usa linhas ordenadas por ID, rail e valor, formato
`id|rail|amount\n`; itens recebidos em ordens diferentes produzem o mesmo
digest.

`SettlementReconciliationResponse` retorna:

| Campo | Tipo Java | Nulo? / formato |
| --- | --- | --- |
| `reconciliationId`, `submissionId` | `UUID` | Não nulos. |
| `batchId`, `status` | `String` | ID de lote e `RECONCILED`/`DIVERGENT`. |
| `referenceDate` | `LocalDate` | Data do batch. |
| `inputDigest`, `sourceDigest` | `String` | 64 hex minúsculos. |
| `expectedCount`, `observedCount`, `matchedCount` | `int` | Quantidades do lote e extrato; matched não excede expected/observed. |
| `expectedVolume`, `observedVolume`, `matchedVolume`, `netVariance` | `BigDecimal` | Escala 2; `netVariance = expected - observed`. |
| `reconciled` | `boolean` | True somente quando todas as linhas têm outcome `CONFERIDO` e totais/contagens fecham. |
| `lines` | `List<SettlementReconciliationLineResult>` | Lista imutável; uma por ID esperado ou observado. |

Cada linha contém `transactionId: Long`, `outcome: String`,
`expectedRail: String?`, `observedRail: String?`,
`expectedAmount: BigDecimal?`, `observedAmount: BigDecimal?`,
`observedCount: int`, `variance: BigDecimal` e
`riskAssessmentDigest: String?`. O construtor legado de 8 campos deixa o
digest da linha nulo.

A tabela `ledger_settlement_reconciliation_line` mantém `expectedRail`,
`observedRail`, `expectedAmount`, `observedAmount`, `observedCount`, `variance`,
`outcome` e `riskAssessmentDigest`. `variance = expected - observed`; faltas
são preservadas, não compensadas contra outra transação. `CONFERIDO` requer
contagem exatamente 1, mesmo rail e mesmo valor. Outros outcomes incluem
`DUPLICATE_REFERENCE`, `MISSING_INTERNAL`, `MISSING_BANK`, `RAIL_MISMATCH` e
`AMOUNT_MISMATCH`. O digest observado é herdado do item interno, portanto um
CARD ausente no extrato ainda retém evidência do lado esperado.

Sucesso dos endpoints de conciliação retorna HTTP 200. Cabeçalho obrigatório
ausente falha no binding Spring; `BusinessException` (por exemplo, assinatura
inválida) não tem mapeamento HTTP próprio e segue o tratamento padrão (500).
Assinatura usa `SETTLEMENT_BANK_HMAC_SECRET`, no mínimo 32 bytes UTF-8; HMAC
SHA-256 em hex minúsculo 64. Para POST, a canonicalização é
`POST\n<batchId>\n<submissionId>\n<inputDigest>`. Lote precisa estar publicado.
Retry da mesma submissão e input retorna o relatório persistido; novo conteúdo
para mesma chave é rejeitado. O core grava relatório, linhas, atualização de
itens e outbox `LEDGER_SETTLEMENT_RECONCILIATION_V1` na transação.

## 5. Banco e compatibilidade histórica

| Migração | Consequência para cartões/liquidação |
| --- | --- |
| [V26](../../core-banking-domain/ledger-service/core/src/main/resources/db/migration/V26__contestacoes_cartao.sql) | Contestação única por UUID e chave idempotente, valor positivo e histórico de decisão. |
| [V27](../../core-banking-domain/ledger-service/core/src/main/resources/db/migration/V27__itens_lote_liquidacao.sql) | Itens com `PIX`/`TED`; a restrição só inclui `CARD` em V34. |
| [V28](../../core-banking-domain/ledger-service/core/src/main/resources/db/migration/V28__persistir_digest_lote_liquidacao.sql) | Digest do batch obrigatório após backfill. |
| [V29](../../core-banking-domain/ledger-service/core/src/main/resources/db/migration/V29__ledger_settlement_reconciliation.sql) | Totais e linhas persistidas, com variância e outcomes verificáveis. |
| [V34](../../core-banking-domain/ledger-service/core/src/main/resources/db/migration/V34__card_settlement_risk_provenance.sql) | Campos de proveniência nullable para compatibilidade; quando presentes, digest hex e rail CARD. |

V34 preserva nulls legados em `transacao`, captura, item e linha conciliada.
Uma digest não nula em item/linha precisa pertencer a CARD; digest malformado
falha no serviço ou `CHECK`. Não há backfill do histórico a partir de analytics.

## 6. Falhas e diagnóstico

| Exceção/motivo exato | Causa provável | Evidência | Reprodução |
| --- | --- | --- | --- |
| `A avaliação de risco pertence a outra transação.` | `transactionId` remoto diferente do pedido. | `validateAssessment`; conferir ID e `assessmentDigest`. | `mvn -f credit-card-domain/pom.xml -Dtest=CardRiskAuthorizationOrchestratorTest test`. |
| `A avaliação aprovada contém sinais incompatíveis.` / `A avaliação de revisão contém sinais incompatíveis.` | Score, reason, alertas ou `requiresManualReview` contraditórios. | `validateDecisionConsistency`; avaliação remota. | Caso `validaVinculoDaTransacaoESemanticaDoContrato`. |
| `A rede aprovou a transação sem código de autorização.` | Resposta aprovada vazia da rede; decisão não é gravada pelo orquestrador. | Adapter `MastercardGateway.AuthorizationResponse`; logs/transporte externo. | `mvn -f credit-card-domain/pom.xml -Dtest=CardAuthorizationServiceTest test`; caso `rejeitaAprovacaoDaRedeSemCodigoDeAutorizacao`. |
| `A autorização precisa conter uma trilha de estágios.` ou `Transição de autorização não permitida` | Resultado analytics inconsistente com máquina de estado. | `CardAuthorizationAnalyticsPublisher.stagePath` e `AuthorizationTrace.move`. | `mvn -f credit-card-domain/pom.xml -Dtest=CardAuthorizationAnalyticsPublisherTest test`. |
| `assessmentAmount` / `riskAssessmentDigest` inválido | Valor remoto não coincide, excede escala, ou digest não é SHA-256 minúsculo de 64. | `RiskAssessmentContract.fromMap`, capture service, `ck_*_risk_assessment_digest`. | `mvn -f core-banking-domain/ledger-service/core/pom.xml -Dtest=CartaoPreAutorizacaoServiceTest test -DargLine=-Dnet.bytebuddy.experimental=true`. |
| `A transação concluída não possui lançamentos contábeis equilibrados: <id>` | Falta débito/crédito, soma não bate, ou classificação contábil de cartão inconsistente. | `LedgerSettlementBatchService.validarLancamentosContabeis`; `lancamento_contabil`, transação. | `mvn -f core-banking-domain/ledger-service/core/pom.xml -Dtest=LedgerSettlementBatchServiceTest test -DargLine=-Dnet.bytebuddy.experimental=true`; caso `naoPublicaLoteQuandoLancamentosContabeisNaoEquilibramTransacao`. |
| `O digest de risco exige modalidade CARD e formato SHA-256.` | Digest em rail diferente ou formato incorreto no publisher. | `normalizeEntry`, `risk_assessment_digest`, `ck_ledger_settlement_item_risk_digest`. | Teste `LedgerSettlementBatchServiceTest` e `LedgerSettlementReconciliationServiceTest`. |
| `Assinatura bancaria invalida` | Header faltante, não é 64 hex minúsculos ou HMAC não bate. | `X-Settlement-Signature`, `SETTLEMENT_BANK_HMAC_SECRET`, `verifySignature`. | Caso `rejectsForgedPartnerSignatureBeforeReadingTheBatch`. |
| `Somente lotes publicados podem receber conciliacao bancaria` | Outbox/batch ainda não publicado. | `ledger_settlement_batch.status`, publisher e `OutboxEventService`. | Caso `refusesToReconcileAnUnpublishedBatch`. |
| `A chave de captura ja utilizada em outra operacao` | `capturaId` repetido com retenção, valor ou digest diferente. | `CartaoPreAutorizacaoService.capturar`; `cartao_pre_autorizacao_captura`. | `mvn -f core-banking-domain/ledger-service/core/pom.xml -Dtest=CartaoPreAutorizacaoServiceTest test -DargLine=-Dnet.bytebuddy.experimental=true`. |

## 7. Validação local e CI

```bash
mvn -f credit-card-domain/pom.xml verify
mvn -f core-banking-domain/ledger-service/core/pom.xml \
  -Dtest=CartaoPreAutorizacaoServiceTest,LedgerSettlementBatchServiceTest,LedgerSettlementReconciliationServiceTest \
  test -DargLine=-Dnet.bytebuddy.experimental=true
```

Fronteiras cobertas por testes: captura parcial/replay e digest opcional,
reconciliação de centavo CARD, conciliação de partida dobrada e
recusa de lote sem lançamentos. A rede, o contrato remoto de risco e a outbox
Kafka real são adaptadores; testes unitários não afirmam resposta de produção,
at-least-once sem duplicação em todos os consumidores, nem timeout/resultado
incerto do processador.

O job CI executa o core ledger em Java 17, não o POM isolado
`credit-card-domain`; rode `mvn -f credit-card-domain/pom.xml verify` localmente.
Consulte [cobertura de CI](../operations/ci-coverage.md),
[V26–V35](../database/flyway-v26-v35.md) e a
[stack local](../operations/local-stack.md).

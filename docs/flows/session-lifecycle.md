# Eventos de ciclo de vida da sessão

O worker Kafka aplica um snapshot por `sessionId` em DynamoDB. Ele não mantém
event sourcing completo, não valida uma árvore de transições de produto e não
garante exactly-once entre DynamoDB e o commit de offsets Kafka.

Fontes: [`SessionLifecycleEvent`](../../dynamodb/src/main/java/br/com/ebc/dynamodb/session/SessionLifecycleEvent.java),
[`DynamoDbSessionEventStore`](../../dynamodb/src/main/java/br/com/ebc/dynamodb/session/DynamoDbSessionEventStore.java),
[`SessionEventProcessor`](../../apache-kafka/src/main/java/br/com/ebc/kafka/session/SessionEventProcessor.java),
[`KafkaSessionConsumer`](../../apache-kafka/src/main/java/br/com/ebc/kafka/session/KafkaSessionConsumer.java)
e [`SessionConsumerRunner`](../../apache-kafka/src/main/java/br/com/ebc/kafka/session/SessionConsumerRunner.java).

## 1. Mensagem Kafka: `SessionLifecycleEvent`

O consumer lê valores UTF-8 como string JSON e desserializa para record Java.
`SessionConsumerRunner` registra `JavaTimeModule` e usa ISO-8601 para `Instant`.
`SessionEventProcessor` desativa `FAIL_ON_UNKNOWN_PROPERTIES`: campos extras
de produtores antigos/novos são ignorados, mas não persistidos.

| Campo JSON | Tipo Java / JSON | Nulo? | Regra validada |
| --- | --- | --- | --- |
| `eventId` | `String` / string | não | Não nulo nem blank; não há regex, limite de tamanho nem formato UUID. Espaço externo não é removido. |
| `sessionId` | `String` / string | não | Não nulo nem blank; chave hash do DynamoDB. Sem regex ou limite declarado no record. |
| `principalId` | `String` / string | não | Não nulo nem blank. |
| `action` | `SessionAction` / string enum | não | Um dos `STARTED`, `RENEWED`, `REVOKED`; nome deve corresponder ao enum. |
| `version` | `long` / inteiro JSON | não | >= 1; versões maiores substituem o snapshot corrente. |
| `occurredAt` | `Instant` / string ISO-8601 com offset/UTC | não | Obrigatório; precisão do `Instant` preservada em atributo textual novo. |
| `expiresAt` | `Instant?` / string ISO-8601 ou null | Condicional | Obrigatório em `STARTED` e `RENEWED`; deve ser estritamente posterior a `occurredAt`. Para `REVOKED`, pode faltar e é ignorado: expiração efetiva vira `occurredAt`. |

JSON inválido vira `IllegalArgumentException("Invalid session event payload")`;
payload vazio falha antes de Jackson. Campo desconhecido é aceito; campo
conhecido mal tipado não é. O DTO não restringe o comprimento dos textos, nem
confere transição semântica entre as ações.

## 2. Snapshot DynamoDB

A tabela padrão é `ebc-sessions`, chave hash string `sessionId`, billing mode
`PAY_PER_REQUEST`, sem sort key ou índice secundário. O item criado contém:

| Atributo | DynamoDB | Presente no item novo | Função / legado |
| --- | --- | --- | --- |
| `sessionId` | `S` | sempre | Chave hash. |
| `principalId` | `S` | sempre | Principal do evento aplicado. |
| `state` | `S` | sempre | `STARTED`, `RENEWED` ou `REVOKED`. |
| `version` | `N` | sempre | Guarda condicional de atualização. |
| `lastEventId` | `S` | sempre | Parte da comparação para replay exato; não é unique global. |
| `occurredAtEpochSeconds` | `N` | sempre | Tempo reduzido a segundos; fallback para snapshot antigo. |
| `occurredAtPrecision` | `S` | sempre | `Instant.toString()`, preserva subsegundos. |
| `expiresAtEpochSeconds` | `N` | sempre | Atributo TTL, em segundos Unix; para revoke usa `occurredAt`. Remoção eventual. |
| `expiresAtPrecision` | `S` | sempre | Valor textual exato da expiração efetiva. |

Em linhas legadas sem `occurredAtPrecision` e `expiresAtPrecision`, o store
reconstrói instantes a partir dos dois atributos Unix em segundos. Se apenas um
dos dois campos de precisão existir, leitura falha com
`DynamoDB session timestamp precision is incomplete`; não há fallback parcial.
Instantes TTL continuam com precisão de segundos mesmo quando a string tem
nanos.

O estado é um snapshot, não histórico. Aplicar um evento de versão maior
substitui o item inteiro. O único limite de estado é a versão: o código permite
`STARTED -> REVOKED`, `REVOKED -> RENEWED` ou outra sequência de ações desde que
a próxima versão seja maior e o evento seja estruturalmente válido.

## 3. Regras de ordenação, replay e commit

| Evento recebido em relação ao snapshot | Resultado do store | Persistência/offset |
| --- | --- | --- |
| Tabela vazia ou versão maior | `APPLIED` | `PutItem` condicional `attribute_not_exists(version) OR version < incoming`; novo snapshot fica persistido. |
| Versão menor | `STALE` | Sem escrita; consumer pode commitar o batch. |
| Mesma versão e mesmos `eventId`, `principalId`, ação e tempos | `DUPLICATE` | Sem escrita; consumer pode commitar o batch. Para item legado, comparação de tempos é reduzida a segundos. |
| Mesma versão com payload divergente | Falha `IllegalStateException("EBC_SES_VERSION_CONFLICT")` | Batch inteiro não é commitado; runner registra conflito e encerra por exceção não tratada. |
| Falha DynamoDB diferente de conflito condicional | Propaga exceção original | Não classificada como stale; sem commit do batch. |

O `eventId` só participa da comparação com o único snapshot atual. Não existe
tabela de eventos processados nem proteção contra o mesmo `eventId` em outra
versão. Eventos fora de ordem com versão menor são ignorados como stale, mesmo
que tragam conteúdo diferente.

Kafka usa `enable.auto.commit=false`, `isolation.level=read_committed`,
`auto.offset.reset=earliest`, `max.poll.records=500`,
`max.poll.interval.ms=300000`; cada `poll` espera até 1 segundo. Os registros
são processados sequencialmente. Depois de processar todos, `commitSync()` é
chamado para o batch; uma falha em qualquer registro impede o commit do batch.
Se o commit falhar, DynamoDB pode já ter aplicado parte ou todos os itens:
reentrega subsequente é resolvida pela regra de versão/replay, não por
transação distribuída.

O worker não envia para dead-letter. `SessionEventProcessor` mantém contadores
em `TransactionMetricsAggregator` em memória, janela padrão de cinco minutos;
o snapshot não é um backend persistente de métricas.

## 4. Inicialização, configuração e operação local

`SessionConsumerRunner` requer estas quatro variáveis:

| Variável | Obrigatória? | Padrão/validação |
| --- | --- | --- |
| `KAFKA_BOOTSTRAP_SERVERS` | sim | Não vazio. |
| `KAFKA_SESSION_GROUP` | sim | Não vazio; Compose usa `ebc-session-state-worker`. |
| `KAFKA_SESSION_TOPIC` | sim | Não vazio; Compose usa `ebc-session-lifecycle`. |
| `AWS_REGION` | sim | Não vazio; Compose usa `us-east-1`. |
| `DYNAMODB_SESSION_TABLE` | não | `ebc-sessions` quando ausente ou blank. |
| `DYNAMODB_ENDPOINT_URL` | não | Sem override usa endpoint AWS do SDK. Se presente precisa de URI absoluta com host e esquema `http` ou `https`. |
| `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` | não no runner | AWS SDK usa sua cadeia padrão; Compose local define valores dummy `local`. |

O runner executa `DescribeTable` na inicialização e exige status `ACTIVE`, ou
falha com `EBC_SES_TABLE_NOT_ACTIVE`. Em local, o perfil `local-data` do
[`infra/docker-compose.yml`](../../infra/docker-compose.yml) provisiona
DynamoDB Local, tabela, TTL e worker; o tópico Kafka deve existir e o serviço
Kafka precisa estar saudável:

```bash
docker compose -f infra/docker-compose.yml --profile local-data up -d \
  dynamodb-local dynamodb-init session-events-worker
docker compose -f infra/docker-compose.yml logs --tail=100 \
  dynamodb-init session-events-worker
```

`dynamodb-init` ativa TTL em `expiresAtEpochSeconds`. O script de provisionamento
AWS [`enable-session-ttl.sh`](../../dynamodb/scripts/enable-session-ttl.sh)
requer `AWS_REGION` e usa credenciais do AWS CLI; não execute contra conta
compartilhada sem selecionar explicitamente ambiente/credencial.

Consulta manual local com AWS CLI (troque o ID pelo valor da mensagem):

```bash
AWS_ACCESS_KEY_ID=local AWS_SECRET_ACCESS_KEY=local AWS_DEFAULT_REGION=us-east-1 \
  aws dynamodb get-item \
  --endpoint-url http://localhost:8000 \
  --table-name ebc-sessions \
  --key '{"sessionId":{"S":"session-123"}}'
```

Um registro expirado ainda pode ser lido até o TTL efetivamente removê-lo.
O próprio `findBySessionId` não compara `expiresAt` com o relógio; clientes
devem interpretar estado e validade, não tomar ausência imediata como garantia
de expiração. DynamoDB Local permite exercício de integração sem provar
consistência, TTL e contenção de produção.

## 5. Erros e troubleshooting

| Exceção/código exato | Causa provável | Onde verificar | Reproduzir/validar |
| --- | --- | --- | --- |
| `Required environment variable is missing: <name>` | Uma das quatro variáveis obrigatórias não foi injetada. | `SessionConsumerRunner.requiredEnvironment`; environment do container. | `docker compose ... logs session-events-worker`; comparar lista de env acima. |
| `DYNAMODB_ENDPOINT_URL is invalid` | URI sem host, esquema ausente ou esquema diferente de http/https. | `createDynamoDbClient`. | Definir endpoint inválido no ambiente de teste e verificar falha de startup; sem endpoint, SDK tenta AWS. |
| `EBC_SES_TABLE_NOT_ACTIVE` | Tabela ausente ou ainda não ativa quando worker inicia. | `DescribeTable`, `dynamodb-init`, tabela `ebc-sessions`. | `docker compose -f infra/docker-compose.yml --profile local-data up -d dynamodb-local dynamodb-init session-events-worker`. |
| `Invalid session event payload` | JSON não desserializável, campo conhecido incompatível ou timestamp inválido. | log do worker, valor Kafka, `SessionEventProcessor.process`. | `mvn -f apache-kafka/pom.xml -Dtest=SessionLifecycleEventTest,DynamoDbSessionEventStoreTest verify`. |
| `version must be positive` / `expiresAt must follow occurredAt` | Versão <=0 ou evento ativo com expiração igual/anterior ao evento. | payload `version`, `action`, `occurredAt`, `expiresAt`. | Teste `rejectsExpiredStartedAndRenewedEvents`. |
| `EBC_SES_VERSION_CONFLICT` | Mesmo `sessionId/version` reapresentado com evento, principal, estado ou instante diferente. | `lastEventId`, `version`, snapshot no DynamoDB; log `EBC_SES_BATCH_ABORTED conflicts=...`. | Teste `rejectsConflictingPayloadsAtTheSameVersion` e `rejectsSameVersionReplayWithDifferentSubsecondTimestamps`. |
| `DynamoDB session timestamp precision is incomplete` | Item misturou campos de precisão novo e epoch-only legado. | Atributos `occurredAtPrecision` e `expiresAtPrecision`. | Teste `rejectsInvalidKeysAndReportsMalformedStoredRows`. |
| `DynamoDB session item is missing <attribute>` / `... has an invalid <attribute>` | Item sem atributo requerido, número/string mal tipado ou instante ISO inválido. | Item consultado via CLI; `string`, `number`, `instant` no store. | Mesma suíte `DynamoDbSessionEventStoreTest`. |
| Falha de `commitSync` | Broker indisponível, sessão Kafka expirada ou commit recusado após escrita no DynamoDB. | `EBC_SES_BATCH_ABORTED ... commitFailures`; offsets do consumer group e snapshot. | Testes de store provam replay local; reproduzir falha de broker requer ambiente Kafka, não é demonstrado por teste unitário. |

Outros eventos de sessão falham e são propagados: o worker não ignora
silenciosamente schema inválido, não converte exceção DynamoDB genérica para
`STALE` e não envia registros inválidos para DLQ.

## 6. Testes e cobertura

```bash
mvn -f apache-kafka/pom.xml verify
```

Os testes mais diretos são:

* `SessionLifecycleEventTest.rejectsExpiredStartedAndRenewedEvents`;
* `SessionLifecycleEventTest.usesTheEventTimeAsTtlForRevokedSessions`;
* `DynamoDbSessionEventStoreTest.classifiesOlderVersionsAsStale`;
* `DynamoDbSessionEventStoreTest.recognizesAnExactVersionReplay`;
* `DynamoDbSessionEventStoreTest.rejectsConflictingPayloadsAtTheSameVersion`;
* `DynamoDbSessionEventStoreTest.rejectsSameVersionReplayWithDifferentSubsecondTimestamps`;
* `DynamoDbSessionEventStoreTest.propagatesDynamoDbFailuresOtherThanStaleVersion`.

Não há job CI dedicado para o POM Kafka; o teste usa DynamoDB mockado e não
testa commit real de offsets, atomicidade Kafka+DynamoDB, corrida de vários
workers nem atraso/remoção real do TTL. Veja a [stack local](../operations/local-stack.md)
e a [matriz de CI](../operations/ci-coverage.md).

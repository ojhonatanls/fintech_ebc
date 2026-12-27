# Eventos de ciclo de vida da sessão

`apache-kafka` consome `KAFKA_SESSION_TOPIC`, desserializa `SessionLifecycleEvent`
e aplica o snapshot em `DynamoDbSessionEventStore`. Compose configura
`ebc-session-lifecycle`, consumer group `ebc-session-state-worker` e DynamoDB
Local; o POM do worker agrega fontes de `dynamodb` e `alexandria-observability`.

A chave do item é `sessionId`; um `PutItem` condicional aceita apenas versão
maior. Versão menor retorna `STALE`, replay exato retorna `DUPLICATE`, e versão
igual divergente falha `EBC_SES_VERSION_CONFLICT`. `REVOKED` expira no instante
do evento; outros estados precisam de `expiresAt` posterior a `occurredAt`.
O TTL usa `expiresAtEpochSeconds` e sua remoção é eventual.

O item é um snapshot, não um log de eventos; testes não cobrem exactly-once,
contenção distribuída ou falhas simultâneas de workers. Alexandria guarda
contadores em memória numa janela padrão de cinco minutos.

Teste associado: `mvn -f apache-kafka/pom.xml verify`. Não há job dedicado no CI.
Veja [stack local](../operations/local-stack.md) e
[`SessionConsumerRunner`](../../apache-kafka/src/main/java/br/com/ebc/kafka/session/SessionConsumerRunner.java).

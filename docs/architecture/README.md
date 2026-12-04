# Arquitetura do ecossistema

## Contexto

A Evolution Bank Corp. é um laboratório de engenharia de software. O repositório reúne serviços e domínios em diferentes estágios de evolução; os diretórios não representam, por si só, processos de deploy independentes. O build do ledger agrega fontes de domínios adicionais por meio do `build-helper-maven-plugin`.

## Componentes principais

| Componente | Localização | Responsabilidade observada |
| --- | --- | --- |
| API Gateway | `api-gateway/` | Encaminha chamadas HTTP para ledger, PIX, crédito e BFF mobile, adicionando metadados de requisição |
| Ledger Core | `core-banking-domain/ledger-service/core/` | APIs de conta, transação, transferência, cartão, crédito, compliance e ledger contábil |
| PIX | `pix-domain/` | Chaves, transferência e processamento PIX agregados no build do core |
| Cartões | `credit-card-domain/` | Autorização, limites e faturas agregados no build do core |
| Risco e compliance | `risk-fraud-compliance/` | Componentes de onboarding, risco e monitoramento |
| Workers | `worker-conciliacao/`, `worker-notificacao/` | Processamentos assíncronos por domínio |
| BFF Mobile | `bff-mobile/` | Contratos direcionados aos clientes móveis |

## Entrada HTTP e roteamento

O gateway escuta na porta `8088` por padrão. Os destinos são configuráveis por variáveis de ambiente e as definições de rota ficam em `api-gateway/config/gateway-routes.yml`, empacotadas como recurso de classe e importadas por `application.yml`.

| Prefixo recebido | Prefixos removidos | Destino configurável |
| --- | ---: | --- |
| `/api/ledger/**` | 2 | `LEDGER_SERVICE_URI` |
| `/api/pix/**` | 1 | `PIX_SERVICE_URI` |
| `/api/credit/**` | 2 | `CREDIT_SERVICE_URI` |
| `/api/bff/**` | 1 | `BFF_SERVICE_URI` |

O filtro global do gateway substitui `X-Request-ID` por um UUID gerado para a chamada, registra `X-Gateway-Timestamp` e envia os cabeçalhos de proteção `X-Content-Type-Options` e `X-Frame-Options`. O serviço de destino recebe o caminho após a remoção dos segmentos indicada na tabela.

## Fluxo de consulta de extrato

1. O cliente envia a requisição com token Bearer ao gateway.
2. O gateway remove `/api/ledger` e encaminha a chamada ao ledger.
3. O filtro JWT do core estabelece o e-mail do titular como principal autenticado.
4. `ConsultarExtratoUseCase` localiza o titular e encaminha a consulta paginada ao serviço de transações.
5. O serviço verifica a titularidade da conta, aplica ordenação determinística e consulta o repositório.

Uma identidade ausente ou sem correspondência retorna ausência de recurso na API. Os erros de domínio e os parâmetros de paginação inválidos são tratados pela rota existente de transações.

## Fluxo de transferência

`TransferenciaService` valida os dados e o titular, consulta a chave de idempotência e adquire as contas com bloqueio pessimista em ordem de identificador. Dentro da transação do banco, atualiza os saldos, grava a transação, registra os lançamentos contábeis, associa a chave de idempotência e enfileira o evento outbox. Os eventos são publicados pelo componente de outbox, separado da alteração do saldo.

Os valores monetários são representados por `BigDecimal`. A transferência usa a chave enviada pelo cliente para que uma repetição da mesma solicitação possa recuperar a transação previamente registrada.

## Persistência e configuração

O ledger usa PostgreSQL e Flyway. O Hibernate está configurado com `ddl-auto: none`; alterações estruturais devem ser registradas em `src/main/resources/db/migration`. Kafka é configurado por `KAFKA_BOOTSTRAP_SERVERS`. Segredos e endereços externos devem ser fornecidos pelo ambiente, nunca adicionados aos arquivos versionados.

## Segurança e limites do laboratório

As APIs do core exigem autenticação, exceto os caminhos públicos declarados em `SecurityConfig`, incluindo autenticação, documentação OpenAPI e recursos de saúde. A aplicação é demonstrativa e não deve ser conectada a contas, credenciais, dados pessoais ou sistemas financeiros reais.

Antes de introduzir uma nova operação financeira, preserve a atomicidade entre saldo, transação, ledger e idempotência; documente mudanças de contrato e cubra os fluxos com testes. Consulte [CONTRIBUTING.md](../../CONTRIBUTING.md) para os comandos de desenvolvimento.

## Verificação local

```bash
mvn -f api-gateway/pom.xml test
mvn -f core-banking-domain/ledger-service/core/pom.xml test
```

O módulo core agrega fontes de outros domínios, então o comando executa os testes encontrados no módulo e nas fontes agregadas.

# Contratos HTTP do laboratório

## Endereços locais

| Serviço | Endereço padrão |
| --- | --- |
| API Gateway | `http://localhost:8088` |
| Ledger Core | `http://localhost:8080` |

As chamadas a seguir usam o gateway. O prefixo `/api/ledger` é removido antes de encaminhar a requisição ao core. As operações protegidas requerem `Authorization: Bearer <token>`.

## Consultar extrato paginado

```http
GET /api/ledger/transacoes/extrato/42?page=0&size=20
Authorization: Bearer <token>
```

O segmento `42` é o identificador da conta. `page` começa em zero, `size` assume `20` por padrão e o serviço aceita tamanhos de `1` a `100`. A consulta retorna a página de transações associadas à conta, em ordem decrescente de criação e com desempate por identificador.

O titular é obtido do token; o cliente não informa um identificador de titular no corpo da requisição. A consulta é rejeitada quando a conta não existe, não pertence ao titular ou os parâmetros de paginação não respeitam os limites.

## Consultar transações por período

```http
GET /api/ledger/transacoes/periodo/42?inicio=2026-01-01&fim=2026-01-31
Authorization: Bearer <token>
```

As datas usam o formato `AAAA-MM-DD`. O dia final é incluído no período pesquisado. A titularidade da conta é verificada antes da consulta.

## Criar transferência

```http
POST /api/ledger/transferencias
Authorization: Bearer <token>
Idempotency-Key: 8fba5a0f-1f12-4c48-b118-8dcb9ad9233b
Content-Type: application/json

{
  "contaOrigem": "100200-1",
  "contaDestino": "300400-2",
  "valor": 125.50,
  "descricao": "Transferência entre contas"
}
```

A chave de idempotência é um UUID e identifica a solicitação para permitir repetição segura. O valor deve ser positivo e ter no máximo duas casas decimais. A resposta bem-sucedida contém a transação registrada. Regras de negócio inválidas são respondidas como `400 Bad Request`.

## Prefixos do gateway

| Recurso público | Caminho encaminhado | Destino |
| --- | --- | --- |
| `/api/ledger/**` | remove os dois primeiros segmentos | `LEDGER_SERVICE_URI` |
| `/api/pix/**` | remove o primeiro segmento | `PIX_SERVICE_URI` |
| `/api/credit/**` | remove os dois primeiros segmentos | `CREDIT_SERVICE_URI` |
| `/api/bff/**` | remove o primeiro segmento | `BFF_SERVICE_URI` |

Os destinos padrão são configurados em `api-gateway/src/main/resources/application.yml`; podem ser substituídos por `LEDGER_SERVICE_URI`, `PIX_SERVICE_URI`, `CREDIT_SERVICE_URI` e `BFF_SERVICE_URI`. As regras de path e remoção de prefixo ficam em `api-gateway/config/gateway-routes.yml`.

## OpenAPI

O ledger publica a especificação em `/v3/api-docs` e a interface em `/swagger-ui/index.html`. Esses caminhos são públicos na configuração atual do core. A interface documenta os controllers carregados pela aplicação; o gateway não agrega especificações de serviços diferentes.

## Respostas e limites

Os exemplos descrevem os controllers e serviços atualmente presentes no laboratório. Campos de persistência podem evoluir junto com os domínios. Não use esses endpoints para operações ou dados reais.

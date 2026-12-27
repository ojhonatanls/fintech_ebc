# Rotas e filtros do gateway

| ID | Entrada | Path removido | Destino |
| --- | --- | --- | --- |
| `ledger-service` | `/api/ledger/**` | 2 segmentos | `LEDGER_SERVICE_URI` |
| `pix-service` | `/api/pix/**` | 1 segmento | `PIX_SERVICE_URI` |
| `credit-service` | `/api/credit/**` | 2 segmentos | `CREDIT_SERVICE_URI` |
| `mobile-bff` | `/api/bff/**` | 1 segmento | `BFF_SERVICE_URI` |

Os destinos locais ficam em `api-gateway/src/main/resources/application.yml`;
path e `StripPrefix` em [`gateway-routes.yml`](../../api-gateway/config/gateway-routes.yml).

Filtros globais executam em ordem: metadados `-100`, shard `-90`, idempotência
`-80`. Metadados substituem `X-Request-ID` e definem trace/headers. Idempotência
valida UUID único não nulo em POST protegidos; não guarda resposta. O filtro de
shard limpa headers do cliente, valida tenant e verifica digest da resposta.

Falhas: chave ou tenant inválidos `400`; timeout do router `504`; indisponível
`503`; contrato/digest inválido `502`. Não há fallback silencioso de shard.
Veja [contratos HTTP](README.md).

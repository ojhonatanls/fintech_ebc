# Stack local

[`infra/docker-compose.yml`](../../infra/docker-compose.yml) conecta Postgres,
Kafka, core, BFF, gateway, shard-router, Mailpit e workers. Configure
`POSTGRES_PASSWORD` e `JWT_SECRET` no ambiente da sessão antes de validar/subir;
não versione `.env` nem credenciais.

```bash
docker compose -f infra/docker-compose.yml config
docker compose -f infra/docker-compose.yml up -d postgres kafka
docker compose -f infra/docker-compose.yml up -d core bff-mobile shard-router api-gateway
```

O perfil `local-data` adiciona DynamoDB Local, init/TTL e worker de sessão:

```bash
docker compose --profile local-data -f infra/docker-compose.yml up -d \
  dynamodb-local dynamodb-init session-events-worker
```

Portas host: Postgres `5433`, core `8080`, Kafka `9092`, DynamoDB `8000`, gateway
`8088`, Mailpit SMTP/UI `1025`/`8025`. `docker compose down` preserva volumes;
apagar volumes é destrutivo. Consulte [checklist do Codespace](codespace-checklist.md).

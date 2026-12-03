# STATE (dia 9)

Empresa: Evolution Bank Corp. (EBC)
Repo: fintech_ebc
Modulos: core (Java 17 / Spring Boot 3.2.5), pacote br.com.ebc.core
Banco: PostgreSQL 16 via docker (infra/docker-compose.yml), db ebc_core, porta 5433
Tabelas: ... + documento_cliente, alerta_pld (V8)
Pacotes: ... + compliance
Endpoints:
  ...
  POST /compliance/documentos
  GET  /compliance/alertas
  PUT  /compliance/alertas/{id}/fechar
Funcionalidades Novas:
  - KYC: Validacao de documentos com latencia simulada
  - PLD: Monitoramento automatico de transacoes suspeitas (valor > 50k ou alta frequencia)
  - Scheduler de Compliance rodando a cada 5 min
Divida Tecnica:
  - Regras de PLD hardcoded no service
  - Monitoramento varre todas as transacoes (ineficiente em producao)
Testes: TransferenciaServiceTest (1 teste)
Pendente: nada ainda

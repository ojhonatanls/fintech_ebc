# STATE (dia 10)

Empresa: Evolution Bank Corp. (EBC)
Repo: fintech_ebc
Modulos: core (Java 17 / Spring Boot 3.2.5), pacote br.com.ebc.core
Banco: PostgreSQL 16 via docker (infra/docker-compose.yml), db ebc_core, porta 5433
Mensageria: Kafka (topicos: ebc-transacoes, ebc-notificacoes)
Seguranca: JWT Stateles com filtro customizado e chave hardcoded
Pacotes Novos: config/security, config/kafka, infrastructure/email
Endpoints Protegidos: Todos exceto /clientes (POST) e /auth/login
Divida Tecnica:
  - Chave secreta do JWT hardcoded no codigo fonte
  - Autenticacao nao valida senha no banco, apenas extrai email do token
  - Kafka configurado mas sem broker rodando no docker-compose ainda
Testes: TransferenciaServiceTest (1 teste)
Pendente: nada ainda

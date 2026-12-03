# STATE (dia 1)

Empresa: Evolution Bank Corp. (EBC)
Modulos: core (Java 17 / Spring Boot 3.2.5), pacote br.com.ebc.core
Banco: PostgreSQL 16 via docker (infra/docker-compose.yml), db ebc_core
Tabelas: cliente, conta (Flyway V1)
Endpoints: GET /contas/{numero}, GET /contas/cliente/{id}, POST /contas
Pendente: nada ainda

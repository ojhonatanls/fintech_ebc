# STATE (dia 11)

Empresa: Evolution Bank Corp. (EBC)
Repo: fintech_ebc
Modulos: core (Java 17 / Spring Boot 3.2.5), pacote br.com.ebc.core
Banco: PostgreSQL 16 via docker (infra/docker-compose.yml), db ebc_core, porta 5433
Mensageria: Kafka integrado ao fluxo de transferencia (fire-and-forget)
Seguranca: Endpoint /auth/login funcional gerando JWT com claims customizadas
Pacotes Novos: application/dtos, interfaces/rest
Endpoints Novos:
  POST /auth/login
  POST /auth/register
Divida Tecnica:
  - Login faz stream em todos os clientes para achar o email (O(N) perigoso)
  - Senhas antigas em texto plano, novas em BCrypt (inconsistencia de seguranca)
  - Falha no envio de evento Kafka nao rollbacka a transacao bancaria
Testes: TransferenciaServiceTest (precisa de update devido ao Kafka)
Pendente: nada ainda

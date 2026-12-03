# STATE (dia 4)

Empresa: Evolution Bank Corp. (EBC)
Repo: fintech_ebc
Modulos: core (Java 17 / Spring Boot 3.2.5), pacote br.com.ebc.core
Banco: PostgreSQL 16 via docker (infra/docker-compose.yml), db ebc_core, porta 5433
Tabelas: cliente, conta (V1), transacao (V2), alteracao cliente (V3), cartao (V4)
Pacotes: cliente, conta, transacao, transferencia, config, exception, util, cartao, gateway, dto
Endpoints:
  GET  /contas/{numero}
  GET  /contas/cliente/{id}
  POST /contas
  GET  /clientes/{id}
  POST /clientes
  GET  /extrato/{numero}
  POST /transferencias
  GET  /cartoes/cliente/{id}
  POST /cartoes/comprar
Seguranca: Spring Security ativo mas permissivo
Validacoes: CPF basico, CVV simples, Limite de credito
Integracoes: GatewayPagamentoService (simulado com random)
Testes: TransferenciaServiceTest (1 teste)
Pendente: nada ainda

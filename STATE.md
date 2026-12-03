# STATE (dia 5)

Empresa: Evolution Bank Corp. (EBC)
Repo: fintech_ebc
Modulos: core (Java 17 / Spring Boot 3.2.5), pacote br.com.ebc.core
Banco: PostgreSQL 16 via docker (infra/docker-compose.yml), db ebc_core, porta 5433
Tabelas: cliente, conta (V1), transacao (V2), alteracao cliente (V3), cartao (V4), emprestimo/parcela (V5)
Pacotes: cliente, conta, transacao, transferencia, config, exception, util, cartao, gateway, dto, emprestimo, agendamento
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
  POST /emprestimos
  GET  /emprestimos/cliente/{id}
Logica Financeira: Calculo de Price manual em EmprestimoService, Gateway simulado com random
Validacoes: CPF basico, CVV simples, Limite de credito, Aprovacao automatica < 5k
Testes: TransferenciaServiceTest (1 teste)
Pendente: nada ainda

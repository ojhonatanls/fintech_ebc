# STATE (dia 7)

Empresa: Evolution Bank Corp. (EBC)
Repo: fintech_ebc
Modulos: core (Java 17 / Spring Boot 3.2.5), pacote br.com.ebc.core
Banco: PostgreSQL 16 via docker (infra/docker-compose.yml), db ebc_core, porta 5433
Tabelas: cliente, conta (V1), transacao (V2+V6), alteracao cliente (V3), cartao (V4), emprestimo/parcela (V5), arquivo_retorno (V6), ativo/carteira/posicao (V7)
Pacotes: cliente, conta, transacao, transferencia, config, exception, util, cartao, gateway, dto, emprestimo, conciliacao, notificacao, investimento, bolsa, agendamento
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
  POST /investimentos/comprar
  GET  /investimentos/carteira/{clienteId}
Funcionalidades Novas:
  - Compra de ativos (CDB/Acoes simuladas)
  - Atualizacao automatica de carteira via Scheduler (a cada 1 min)
  - Integracao com BolsaService (cotacoes aleatorias)
  - Divida tecnica: N+1 query no BatchScheduler
Testes: TransferenciaServiceTest (1 teste)
Pendente: nada ainda

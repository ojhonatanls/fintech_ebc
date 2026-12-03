# STATE (dia 8)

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
  PUT  /contas/{id}/bloquear
  GET  /clientes/{id}
  GET  /clientes
  POST /clientes
  PUT  /clientes/{id}
  GET  /extrato/{numero}
  POST /transferencias
  GET  /cartoes/cliente/{id}
  POST /cartoes/comprar
  POST /emprestimos
  GET  /emprestimos/cliente/{id}
  POST /investimentos/comprar
  GET  /investimentos/carteira/{clienteId}
Alteracoes Recentes:
  - TransferenciaService: Blacklist hardcoded, limite de horario, logs verbosos
  - ContaController: Endpoint de bloqueio, geracao automatica de numero de conta
  - ClienteController: Listagem geral, update de dados, salvamento de senha em texto plano (seguranca critica)
Testes: TransferenciaServiceTest (1 teste)
Pendente: nada ainda

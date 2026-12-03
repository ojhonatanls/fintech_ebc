# STATE (dia 6)

Empresa: Evolution Bank Corp. (EBC)
Repo: fintech_ebc
Modulos: core (Java 17 / Spring Boot 3.2.5), pacote br.com.ebc.core
Banco: PostgreSQL 16 via docker (infra/docker-compose.yml), db ebc_core, porta 5433
Tabelas: cliente, conta (V1), transacao (V2+V6), alteracao cliente (V3), cartao (V4), emprestimo/parcela (V5), arquivo_retorno (V6)
Pacotes: cliente, conta, transacao, transferencia, config, exception, util, cartao, gateway, dto, emprestimo, conciliacao, notificacao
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
Funcionalidades Novas:
  - Conciliacao bancaria via arquivo texto (CNAB simulado)
  - Notificacoes assincronas (Thread.sleep simulando rede)
  - DateUtil com fallback silencioso para datas invalidas
Testes: TransferenciaServiceTest (1 teste)
Pendente: nada ainda

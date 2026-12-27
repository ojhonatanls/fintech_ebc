# Navegação da documentação

Esta pasta é o guia de leitura do monorepo; as implementações e os workflows
continuam sendo a fonte de verdade.

## Comece por aqui

- [Arquitetura e matriz das 22 pastas](architecture/README.md)
- [Rotas HTTP, feed e contratos de borda](api/README.md)
- [Cobertura de testes do CI](operations/ci-coverage.md)
- [Topologia local com Docker Compose](operations/local-stack.md)
- [Ferramentas disponíveis no Codespace](operations/codespace-checklist.md)

## Fluxos

- [PIX MED: replay, paginação, evidência e outbox](flows/pix-med-evidence.md)
- [Autorização e liquidação de cartão](flows/card-authorization-settlement.md)
- [Eventos de sessão: Kafka, DynamoDB e métricas](flows/session-lifecycle.md)
- [Referência de migrations Flyway V26–V35](database/flyway-v26-v35.md)
- [Rotas e filtros do gateway](api/gateway-routing.md)
- [Limites de paginação no feed mobile](api/mobile-feed-pagination.md)

## Como usar

1. Use a matriz da arquitetura para achar o módulo e o comando local.
2. Confira a referência do fluxo antes de seguir um contrato entre domínios.
3. Compare o comando local com a cobertura explícita do workflow; eles não são
   sempre equivalentes.
4. Abra os links de implementação para confirmar nomes de campos e regras antes
   de alterar um contrato.

Os endereços, limites e esquemas descritos aqui refletem o estado versionado no
repositório e não são uma promessa de compatibilidade externa.

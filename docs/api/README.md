# Contratos HTTP do laboratório

## Endereços locais

| Serviço | Endereço padrão |
| --- | --- |
| API Gateway | `http://localhost:8088` |
| Ledger Core | `http://localhost:8080` |
| BFF mobile | `http://localhost:8083` na rede Compose |

As chamadas a seguir usam o gateway. O prefixo `/api/ledger` é removido antes de encaminhar a requisição ao core. As operações protegidas requerem `Authorization: Bearer <token>`.

## Consultar extrato paginado

```http
GET /api/ledger/transacoes/extrato/42?page=0&size=20
Authorization: Bearer <token>
```

O segmento `42` é o identificador da conta. `page` começa em zero, `size` assume `20` por padrão e o serviço aceita tamanhos de `1` a `100`. A consulta retorna a página de transações associadas à conta, em ordem decrescente de criação e com desempate por identificador.

O titular é obtido do token; o cliente não informa um identificador de titular no corpo da requisição. A consulta é rejeitada quando a conta não existe, não pertence ao titular ou os parâmetros de paginação não respeitam os limites.

## Consultar transações por período

```http
GET /api/ledger/transacoes/periodo/42?inicio=2026-01-01&fim=2026-01-31
Authorization: Bearer <token>
```

As datas usam o formato `AAAA-MM-DD`. O dia final é incluído no período pesquisado. A titularidade da conta é verificada antes da consulta.

## Criar transferência

```http
POST /api/ledger/transferencias
Authorization: Bearer <token>
Idempotency-Key: 8fba5a0f-1f12-4c48-b118-8dcb9ad9233b
Content-Type: application/json

{
  "contaOrigem": "100200-1",
  "contaDestino": "300400-2",
  "valor": 125.50,
  "descricao": "Transferência entre contas"
}
```

A chave de idempotência é um UUID e identifica a solicitação para permitir repetição segura. O valor deve ser positivo e ter no máximo duas casas decimais. A resposta bem-sucedida contém a transação registrada. Regras de negócio inválidas são respondidas como `400 Bad Request`.

## Prefixos do gateway

| Recurso público | Caminho encaminhado | Destino |
| --- | --- | --- |
| `/api/ledger/**` | remove os dois primeiros segmentos | `LEDGER_SERVICE_URI` |
| `/api/pix/**` | remove o primeiro segmento | `PIX_SERVICE_URI` |
| `/api/credit/**` | remove os dois primeiros segmentos | `CREDIT_SERVICE_URI` |
| `/api/bff/**` | remove o primeiro segmento | `BFF_SERVICE_URI` |

Os destinos padrão são configurados em `api-gateway/src/main/resources/application.yml`; podem ser substituídos por `LEDGER_SERVICE_URI`, `PIX_SERVICE_URI`, `CREDIT_SERVICE_URI` e `BFF_SERVICE_URI`. As regras de path e remoção de prefixo ficam em `api-gateway/config/gateway-routes.yml`.

As quatro rotas são definidas por `Path` e `StripPrefix`; não existe reescrita de
payload ou agregação de OpenAPI entre destinos. O prefixo removido é parte do
contrato: por exemplo, `/api/bff/mobile/home-feed` chega ao BFF como
`/bff/mobile/home-feed`, e `/api/ledger/pix/devolucoes/...` chega ao core como
`/pix/devolucoes/...`.

## Feed mobile

```http
GET /api/bff/mobile/home-feed
Authorization: Bearer <token>
```

O controller do BFF encaminha a autorização ao core e entrega o resumo das contas,
saldo consolidado, últimas transações e histórico recente de devoluções PIX. Os
clientes web, Android e iOS consomem o feed por esse endpoint; os clientes podem
validar e formatar o contrato, mas não devem reconstruir saldos a partir da lista
limitada de transações.

O feed é uma visão resumida, não um extrato completo. O BFF limita o conjunto de
transações por conta e ao longo do feed, e o histórico de devoluções é consultado
separadamente por transação PIX recebida. Consulte
[paginação e limites do feed](mobile-feed-pagination.md) para o limite exato de
páginas, campos opcionais e comportamento perante eventos legados.

Os filtros de busca, conta e período da aplicação web operam no conjunto já
recebido. Eles não solicitam outra página ao core e não expandem o horizonte do
feed. O cliente pode exibir menos itens que o servidor, mas não deve apresentar
um resultado filtrado localmente como se fosse a totalidade histórica da conta.

## Histórico de devoluções PIX

```http
GET /api/ledger/pix/devolucoes/{originalEndToEndId}?pagina=0&tamanhoPagina=20
Authorization: Bearer <token>
```

O core usa `pagina` começando em zero e `tamanhoPagina` entre 1 e 100, com padrão
20. O repositório aplica ordenação por criação decrescente e identificador
decrescente e verifica a titularidade da conta vinculada antes de devolver os
registros. O número da transação original e os totais da devolução acompanham o
resultado paginado.

O BFF solicita até duas páginas de dez elementos por transação original e conserva
no feed até vinte devoluções recentes no total. A validação do BFF confere que
cada página pertence à transação esperada, que totais opcionais não contradizem
os itens e que um `refundId` repetido não muda de conteúdo. Não interprete o
limite do feed como limite de armazenamento do core.

Campos de paginação adicionados ao corpo do histórico são opcionais para
compatibilidade com respostas antigas. Quando ausentes, o BFF decide se consulta
a próxima página pela quantidade recebida; um campo presente e inconsistente
causa falha explícita em vez de ser descartado.

## Autorização de cartão e contrato analítico

A autorização de cartão é um contrato separado dos exemplos de transferência
acima. O motor valida a solicitação, obtém a decisão de risco e consulta o gateway
de rede; as transições do fluxo e os fatores são publicados no evento analítico.
Quando disponível, `riskAssessmentDigest` segue a decisão e a captura. A migration
V34 preserva a referência nas transações e linhas de liquidação `CARD`; veja
[o fluxo e seus pontos de persistência](../flows/card-authorization-settlement.md).

## Filtros globais e cabeçalhos

O filtro de metadados atribui um `X-Request-ID` novo, marca timestamp/rota/duração
e valida o `traceparent` recebido para propagar o trace ID com um novo span ID.
Na resposta também define cabeçalhos de proteção e desabilita cache nas rotas
financeiras. Um identificador de requisição enviado pelo cliente não é identidade
confiável nem chave de idempotência.

O filtro de idempotência é uma validação de entrada, não um cache distribuído de
respostas. Para os `POST` protegidos, ele exige um único UUID não nulo em
`Idempotency-Key`, normaliza a representação e responde `400` quando ausente,
duplicado ou malformado. O core ainda precisa persistir e aplicar a chave dentro
da transação financeira.

Com o roteamento por shard habilitado, o gateway descarta os cabeçalhos de shard
apresentados pelo cliente, valida `X-Tenant-ID` e consulta o router antes de
encaminhar o ledger. O gateway só injeta `X-Storage-Shard` e
`X-Shard-Generation` após validar a resposta do router. Timeout resulta em
`504`; indisponibilidade e respostas inválidas não fazem fallback silencioso para
um shard padrão.

Consulte [a matriz de rotas e filtros](gateway-routing.md) para os caminhos
protegidos, ordens dos filtros e códigos de falha do roteamento.

## Exemplos de chamada

As chamadas protegidas devem usar um token emitido pelo fluxo de autenticação do
ambiente local. Não reutilize tokens do Codespace em exemplos, issues ou commits.

```bash
curl --fail-with-body \
  -H "Authorization: Bearer <token>" \
  "http://localhost:8088/api/bff/mobile/home-feed"
```

```bash
curl --fail-with-body \
  -H "Authorization: Bearer <token>" \
  "http://localhost:8088/api/ledger/pix/devolucoes/<end-to-end-id>?pagina=0&tamanhoPagina=20"
```

Os placeholders acima não são valores de produção. A topologia que fornece os
destinos e portas está descrita em [local-stack.md](../operations/local-stack.md).

## OpenAPI

O ledger publica a especificação em `/v3/api-docs` e a interface em `/swagger-ui/index.html`. Esses caminhos são públicos na configuração atual do core. A interface documenta os controllers carregados pela aplicação; o gateway não agrega especificações de serviços diferentes.

## Respostas e limites

Os exemplos descrevem os controllers e serviços atualmente presentes no laboratório. Campos de persistência podem evoluir junto com os domínios. Não use esses endpoints para operações ou dados reais.

### Interpretação de falhas

| Situação | Resposta esperada na borda |
| --- | --- |
| Token ausente ou inválido no core | `401`/`403` conforme a validação de autenticação e autorização |
| Conta inexistente ou não pertencente ao titular | Ausência de recurso sem expor dados de outro titular |
| Paginação fora dos limites do core | `400` |
| `Idempotency-Key` ausente/duplicada/malformada nos caminhos protegidos | `400` antes de encaminhar a operação |
| Tenant inválido para uma rota que exige shard | `400` |
| Timeout ao consultar shard-router | `504` |
| Router indisponível ou contrato/digest incompatível | `503`/`502`, sem rota alternativa automática |

O filtro não converte todas as exceções do serviço em um formato uniforme. Para
diagnóstico, correlacione o `X-Request-ID` gerado pelo gateway com os logs e
identifique qual camada respondeu antes de assumir que o erro veio do controller
de destino.

### Cobertura dos clientes

O `web-app` executa busca e filtros no feed já carregado. O Android valida campos
essenciais e converte valores monetários para `BigDecimal` com duas casas. O
cliente iOS valida unicidade dos IDs, vínculo das transações com contas e
conservação do saldo consolidado. Os três clientes acessam o caminho BFF; somente
o BFF faz a paginação do histórico de devolução PIX descrita nesta página.

### Referências de implementação

- Rotas declarativas: [`gateway-routes.yml`](../../api-gateway/config/gateway-routes.yml)
- Metadados: [`GatewayMetadataFilter.java`](../../api-gateway/src/GatewayMetadataFilter.java)
- Idempotência de borda: [`GatewayIdempotencyFilter.java`](../../api-gateway/src/GatewayIdempotencyFilter.java)
- Roteamento por tenant: [`GatewayShardRoutingFilter.java`](../../api-gateway/src/GatewayShardRoutingFilter.java)
- Agregação do feed e paginação PIX: [`MobileFeedService.java`](../../bff-mobile/src/MobileFeedService.java)
- Endpoint do core: [`PixDevolucaoController.java`](../../core-banking-domain/ledger-service/core/src/main/java/br/com/ebc/core/interfaces/rest/PixDevolucaoController.java)

## Tradução de caminhos

Os caminhos abaixo mostram o efeito do filtro de prefixo, não uma segunda rota
registrada no serviço:

| Requisição no gateway | Caminho encaminhado |
| --- | --- |
| `/api/ledger/transacoes/extrato/42?page=0&size=20` | `/transacoes/extrato/42?page=0&size=20` |
| `/api/ledger/pix/devolucoes/e2e-123?pagina=0&tamanhoPagina=10` | `/pix/devolucoes/e2e-123?pagina=0&tamanhoPagina=10` |
| `/api/pix/transferencias` | `/pix/transferencias` |
| `/api/bff/mobile/home-feed` | `/bff/mobile/home-feed` |

Os dois primeiros removem dois segmentos; os dois últimos removem um. Query
parameters e corpo são encaminhados, não reinterpretados pelo filtro de rota.

## Cabeçalhos de borda

`X-Request-ID` é gerado pelo gateway em cada chamada. Se o cliente enviar esse
cabeçalho, o valor não é preservado; use a resposta do gateway para correlação.
Um `traceparent` válido mantém o trace ID e recebe novo span ID. Um valor ausente
ou malformado inicia um trace local.

`X-Gateway-Timestamp`, `X-Gateway-Route` e `X-Gateway-Duration-Millis` aparecem
na resposta. Para as quatro rotas financeiras, o gateway define `Cache-Control:
no-store` e `Pragma: no-cache`, além dos cabeçalhos de segurança. Métricas de
request são contadores em memória, limitados por número de rotas observadas.

`X-Tenant-ID` é entrada do filtro de shard; `X-Storage-Shard` e
`X-Shard-Generation` são saídas calculadas. A resposta do router precisa apontar
para o tenant recebido e ter digest válido. Não encaminhe um header de shard
fornecido pela aplicação cliente como autoridade.

## Retry e idempotência

O gateway valida chaves em POST selecionados de ledger e PIX. A validação exige
um UUID único, canônico após normalização, não nulo. Um `400` nessa etapa indica
que o destino ainda não recebeu a solicitação. Um `2xx` não significa que a
chave foi armazenada pela borda: o core mantém a responsabilidade de impedir
duplicação financeira.

Em timeout após o destino ter iniciado uma operação, o cliente deve reutilizar a
mesma chave persistida pelo caso de uso; gerar outra chave transforma a tentativa
em uma operação nova. A borda não mantém payload/resposta para resolver o estado
ambíguo de uma chamada concluída sem resposta.

## Paginação: extrato e devolução não são o mesmo contrato

O extrato de transações usa `page`/`size`, com página zero e tamanho padrão 20;
o serviço limita `size` a 100. O histórico PIX usa `pagina`/`tamanhoPagina` e
resposta própria que inclui a transação original, totais e devoluções. Não
misture os nomes entre endpoints.

O BFF solicita dez devoluções por página e faz até duas requisições para cada
transação PIX elegível do feed. A tela recebe apenas o recorte recente; não há
cursor de continuação exposto ao cliente mobile. O limite de 20 devoluções no
feed é distinto do máximo 100 aceito pelo controller do core.

## Verificação de borda

```bash
mvn -f api-gateway/pom.xml test
mvn -f bff-mobile/pom.xml test
mvn -f core-banking-domain/ledger-service/core/pom.xml test \
  -DargLine=-Dnet.bytebuddy.experimental=true
```

O workflow executa `mvn -B verify` para gateway e BFF com Java 17 e o job `core`
para controllers e serviços do ledger. A suíte Python do BFF não está nesse job.
Rotas e comportamento precisam ser conferidos em
[`gateway-routing.md`](gateway-routing.md) e
[`mobile-feed-pagination.md`](mobile-feed-pagination.md).

### Antes de adicionar um consumidor

Confirme que o novo cliente usa o prefixo público do gateway em vez de assumir
uma porta interna do Compose. O endereço interno do BFF (`8083`) não é publicado
no host pela configuração observada; `8088` é a porta pública do gateway.

Não envie saldo calculado pelo cliente como autoridade para uma operação. Os
valores do feed são para exibição; titularidade, elegibilidade, idempotência e
persistência continuam validadas no core.

Não use a paginação do histórico PIX para percorrer transações do extrato. O
feed atual busca o extrato por conta e resume uma janela; o endpoint de devolução
é uma coleção separada, ordenada pelo core. Para uma experiência de histórico
completo seria necessário um contrato paginado próprio, não remover o limite da
home.

### Compatibilidade dos campos

Os clientes aceitam alguns campos opcionais para ler respostas de versões
anteriores. Isso não autoriza omitir identificadores, valores ou datas que o
consumidor exige para validar a resposta. Quando um campo opcional de resumo está
presente, o BFF compara-o com os itens em vez de preferir silenciosamente uma
fonte sobre a outra.

Os exemplos deste guia usam os nomes serializados pelos controllers. Os nomes
Java internos, o schema Datomic e as colunas SQL podem ser diferentes e não
devem ser substituídos por uma transformação implícita no cliente.

## Revisão de mudanças de contrato

Antes de alterar uma resposta pública, localize os usos dos três consumidores:

| Consumidor | Entrada observada | Validações relevantes |
| --- | --- | --- |
| Web | `/api/bff/mobile/home-feed` via `web-app/src/api.js` | trata arrays ausentes como vazios e filtros são locais |
| Android | mesmo feed em `EbcBankApi.loadFeed` | exige valores monetários com até duas casas e IDs positivos |
| iOS | mesmo feed em `EbcAPI.homeFeed` | valida unicidade dos IDs, relações e soma dos saldos |

O feed é carregado depois do login e protegido com Bearer token. A web limpa a
senha após autenticar; os apps móveis guardam somente o token necessário à
chamada. Não inclua credenciais em URL, query string, logs ou exemplos.

Para introduzir um campo:

1. identifique se ele é obrigatório ou opcional no contrato serializado;
2. decida como versões legadas sem o campo são lidas;
3. mantenha validações de valor e identidade no servidor;
4. ajuste os clientes que consomem o campo;
5. adicione teste de contrato no módulo produtor e execute os checks dos clientes
   disponíveis;
6. confirme se o workflow cobre esses testes ou apenas compila o cliente.

Um payload com campos desconhecidos pode ser aceito por alguns leitores, mas isso
não significa que todo consumidor ignore campos inválidos. Não use tolerância a
campo extra para ocultar divergência em `statusSequence`, totais ou digest.

O endpoint de login usado pelos clientes é `/api/ledger/auth/login`. Para uma
sessão protegida, envie o token somente em `Authorization`; o gateway acrescenta
metadados de request e o core continua responsável por autenticar e autorizar o
titular. A configuração local e as portas estão em
[local-stack.md](../operations/local-stack.md).

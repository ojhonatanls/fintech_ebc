# Arquitetura do ecossistema

## Propósito e limites

A Evolution Bank Corp. é um laboratório de engenharia de software. O monorepo reúne
serviços e domínios em diferentes estágios de evolução; diretórios não representam,
por si só, processos de deploy independentes. Use esta página para localizar o
responsável provável, escolher um comando de verificação e entender quais caminhos
o workflow atual realmente cobre.

O conteúdo descreve código e configuração versionados, não uma arquitetura
contratual para clientes externos. Não conecte o laboratório a contas, credenciais,
dados pessoais ou sistemas financeiros reais.

- [Matriz das 22 pastas](README.md#mapa-das-22-pastas)
- [Fluxos PIX MED, CARD e sessão](../README.md#fluxos)
- [Contratos HTTP e gateway](../api/README.md)
- [Cobertura do workflow](../operations/ci-coverage.md)
- [Topologia local](../operations/local-stack.md)

## Composição

### Core e fontes agregadas

O módulo executável principal é
[`core-banking-domain/ledger-service/core`](../../core-banking-domain/ledger-service/core/pom.xml).
Ele usa Spring Boot 3.2.5, Java 17, PostgreSQL, JPA e Flyway. O `pom.xml` do core
adiciona diretórios de produção de PIX, cartões, risco/compliance, investimentos,
boletos/TED e server-driven UI por meio do `build-helper-maven-plugin`.

Essa agregação reduz o número de artefatos executáveis, mas não transforma cada
subdiretório em módulo Maven filho. Existem POMs próprios em alguns domínios; quando
precisar executar testes de um domínio isoladamente, use esse POM. O job `core` do
CI verifica o POM do ledger, não todos os testes isolados de cada POM do monorepo.

### Serviços e adaptadores

O gateway é Spring Cloud Gateway reativo e concentra encaminhamento, metadados,
validação de chaves de idempotência e consulta de roteamento por tenant. O BFF
mobile oferece o feed para clientes e também mantém adaptadores Python de contrato.
Workers Java e Python coexistem em `worker-conciliacao` e `worker-notificacao`.
Os componentes Kafka/DynamoDB/Alexandria de eventos de sessão são compilados em
conjunto pelo POM de `apache-kafka`.

### Dados e infraestrutura

O PostgreSQL do core evolui por migrations Flyway; os diretórios `scripts-db` e
`datomic` são superfícies auxiliares distintas, não substituem as migrations do
ledger. `data-pipelines` contém ETL Python, um reconciliador Python com dependência
PostgreSQL e um job Scala/Spark. `aws-s3` produz lotes e manifests compatíveis com
prefixos de retenção; o comando versionado materializa arquivos locais e não é, por
si só, um cliente de upload AWS.

`infra/docker-compose.yml` descreve a topologia de desenvolvimento. `iac-definitions`
mantém Terraform para AWS, incluindo VPC, RDS, EKS, DynamoDB e identidade do worker.
O conteúdo do Terraform não é aplicado pelo workflow de CI.

## Mapa das 22 pastas

| Pasta | Responsabilidade observada | Runtime principal |
| --- | --- | --- |
| `alexandria-observability/` | Agregação em janela, métricas de reconciliação e dashboards de transação/sessão | Java 17, Maven |
| `apache-kafka/` | Consumer do ciclo de vida de sessão; compila fontes de DynamoDB, Alexandria e SDUI | Java 17, Maven, Kafka clients |
| `api-gateway/` | Rotas HTTP, metadados, filtro de idempotência e roteamento de shard | Java 17, Spring Cloud Gateway |
| `app-android/` | Cliente Android de login e feed mobile | Kotlin, Gradle 8.9, Android SDK |
| `app-ios/` | Cliente iOS e adaptador de rede Swift | Swift 5.9, SwiftPM, Xcode |
| `aws-s3/` | Validação e empacotamento local de evidências/lotes com chave e digest de objeto | Python, biblioteca padrão |
| `bff-mobile/` | Feed mobile Java e agregadores/contratos Python | Java 17, Spring; Python |
| `core-banking-domain/` | Ledger, contas, transações, PIX, cartão, outbox e persistência relacional | Java 17, Spring Boot, PostgreSQL/Flyway |
| `credit-card-domain/` | Motor de autorização, limites, fatura, rede e publicação analítica | Java 17, Maven |
| `data-pipelines/` | ETL regulatório, analytics de cartão, conciliação Python e job Scala | Python 3.11 no CI; Scala/Spark |
| `datomic/` | Schema EDN-like e validador Python de atributos do ledger | Python, schema `.dtm` |
| `dynamodb/` | Contrato e persistência de snapshots de sessão; script de TTL | Java 17/AWS SDK, shell |
| `iac-definitions/` | Recursos AWS e identidade/permissions do session worker | Terraform >= 1.6 |
| `infra/` | Compose local, preflight e configuração dos serviços de desenvolvimento | Docker Compose, Python |
| `pix-domain/` | Chaves, transferência, SPI e estados de devolução PIX/MED | Java 17, Maven |
| `risk-fraud-compliance/` | Scoring, fila manual, AML e contratos de risco | Python; algumas fontes Java agregadas pelo core |
| `scripts-db/` | Operações SQL administrativas do PostgreSQL | SQL/PostgreSQL |
| `server-driven-ui/` | Renderização e contratos de telas mobile orientados por servidor | Java 17, Maven |
| `shard-router/` | Decisão de shard por tenant, topologia e endpoint de saúde | Python |
| `web-app/` | Cliente web React para login, feed e histórico de devoluções PIX | JavaScript, Node 20, Vite |
| `worker-conciliacao/` | Reconciliação batch Java e adaptadores/analisadores Python | Java 17, Maven; Python |
| `worker-notificacao/` | Consumo/envio de notificações Java e dispatcher Python legado | Java 17, Maven; Python |

Os comandos e a cobertura de CI variam entre diretórios; consulte a matriz abaixo
antes de interpretar um `mvn verify` do core como validação de todo o monorepo.

## Verificação por pasta: local e CI

Os comandos desta tabela partem da raiz do repositório. As versões locais podem
divergir das versões fixadas no workflow. Não há job dedicado para cada diretório.

| Pasta | Verificação local | Cobertura declarada no CI |
| --- | --- | --- |
| `alexandria-observability/` | `mvn -f alexandria-observability/pom.xml verify` | Sem job próprio; o POM de `apache-kafka` agrega código de produção, mas esse módulo não é executado pelo workflow |
| `apache-kafka/` | `mvn -f apache-kafka/pom.xml verify` | Sem job próprio |
| `api-gateway/` | `mvn -f api-gateway/pom.xml verify` | Job `api-gateway`: Java 17, `mvn -B verify` |
| `app-android/` | `gradle -p app-android :app:testDebugUnitTest` | Job `app-android`: instala Android platform 35/build-tools 35.0.0 e executa `:app:assembleDebug`; não chama a tarefa de testes unitários |
| `app-ios/` | `swift test --package-path app-ios` | Job `app-ios`: `xcodebuild` no macOS para iOS Simulator; não executa `swift test` |
| `aws-s3/` | `python3 -m unittest discover -s aws-s3` | Sem job próprio |
| `bff-mobile/` | `mvn -f bff-mobile/pom.xml verify` e `python3 -m unittest discover -s bff-mobile` | Job `bff-mobile`: Java 17, `mvn -B verify`; testes Python não aparecem nesse job |
| `core-banking-domain/` | `mvn -f core-banking-domain/ledger-service/core/pom.xml verify` | Job `core`: Java 17, `mvn -B verify` no POM do ledger |
| `credit-card-domain/` | `mvn -f credit-card-domain/pom.xml verify` | Não há job separado; o job `core` adiciona fontes Java do domínio ao build do ledger |
| `data-pipelines/` | `python3 -m unittest discover -s data-pipelines`; para conciliação, `python3 -m pytest data-pipelines/conciliacao-py` | Job `python`: Python 3.11, instala `conciliacao-py/requirements.txt` e executa `pytest` nesse diretório |
| `datomic/` | `python3 -m unittest discover -s datomic/tests` | Sem job próprio |
| `dynamodb/` | `mvn -f apache-kafka/pom.xml verify` compila o store e executa seus testes associados | Sem job próprio; os testes estão no módulo `apache-kafka`, ausente do workflow |
| `iac-definitions/` | `terraform -chdir=iac-definitions/terraform fmt -check`; depois `init -backend=false` e `validate` | Sem job próprio |
| `infra/` | `python3 -m unittest discover -s infra/tests`; Compose: `docker compose -f infra/docker-compose.yml config` | Sem job próprio |
| `pix-domain/` | `mvn -f pix-domain/pom.xml verify` | Não há job separado; o job `core` adiciona fontes Java de PIX ao build do ledger |
| `risk-fraud-compliance/` | `python3 -m unittest discover -s risk-fraud-compliance` | Sem job Python próprio; `core` agrega fontes Java selecionadas do domínio |
| `scripts-db/` | Com PostgreSQL disponível e variáveis libpq configuradas: `psql -v ON_ERROR_STOP=1 -f scripts-db/maintenance.sql` | Sem job próprio |
| `server-driven-ui/` | `mvn -f server-driven-ui/pom.xml verify` | Sem job próprio; o POM `core` adiciona `server-driven-ui/src` como fonte Java de produção |
| `shard-router/` | `python3 -m unittest discover -s shard-router/src` | Sem job próprio |
| `web-app/` | `npm --prefix web-app test` e `npm --prefix web-app run build` | Job `web-app`: Node 20, `npm install --no-package-lock` e `npm run build`; não chama `npm test` |
| `worker-conciliacao/` | `mvn -f worker-conciliacao/pom.xml verify` e `python3 -m unittest discover -s worker-conciliacao` | Job `worker-conciliacao`: Java 17, `mvn -B verify`; suíte Python não aparece no job |
| `worker-notificacao/` | `mvn -f worker-notificacao/pom.xml verify` e `python3 -m unittest discover -s worker-notificacao` | Job `worker-notificacao`: Java 17, `mvn -B verify`; suíte Python não aparece no job |

O workflow está em
[`.github/workflows/ci.yml`](../../.github/workflows/ci.yml). Ele tem nove jobs: `core`, `python`,
`api-gateway`, `bff-mobile`, `worker-conciliacao`, `worker-notificacao`,
`app-android`, `app-ios` e `web-app`. A ausência de um job listado acima significa
que o workflow atual não executa uma verificação específica para aquela pasta.

### Java em Codespaces

O alvo de compilação Java é 17, enquanto um Codespace pode ter um JDK mais recente.
Verifique primeiro:

```bash
java -version
mvn -version
```

Com Java 25, execute os testes Maven com a opção de compatibilidade do Byte Buddy:

```bash
mvn -f core-banking-domain/ledger-service/core/pom.xml test \
  -DargLine=-Dnet.bytebuddy.experimental=true
```

Use o mesmo `-DargLine` no POM do módulo que estiver verificando. Não altere o
alvo do projeto apenas para acomodar a máquina local.

### Python e dependências

As suítes de `unittest` acima usam a biblioteca padrão; `data-pipelines/conciliacao-py`
declara `pytest` e `psycopg2-binary` em seu `requirements.txt`. O CI usa Python
3.11 para esse job, mas não fixa a versão das suítes Python não cobertas pelo
workflow. O Codespace verificado durante esta atualização usa Python 3.14; uma
execução local bem-sucedida não substitui a execução em Python 3.11 no CI.

```bash
python3 --version
python3 -m unittest discover -s risk-fraud-compliance
python3 -m pytest data-pipelines/conciliacao-py
```

Instale apenas as dependências declaradas pelo módulo e não coloque credenciais
ou arquivos de ambiente no repositório.

## Topologia de desenvolvimento

[`infra/docker-compose.yml`](../../infra/docker-compose.yml) conecta PostgreSQL,
Kafka, core, BFF, gateway, shard-router, Mailpit e notificações. O perfil
`local-data` acrescenta DynamoDB Local, inicialização da tabela de sessões e
`session-events-worker`. A topologia não executa serviços AWS reais.

| Serviço | Porta padrão publicada no host |
| --- | ---: |
| PostgreSQL | `5433` |
| Core | `8080` |
| Kafka externo | `9092` |
| DynamoDB Local (`local-data`) | `8000` |
| BFF mobile | `8083` (rede Compose) |
| Gateway | `8088` |
| Mailpit SMTP | `1025` |
| Mailpit UI | `8025` |

Os serviços que escrevem no PostgreSQL requerem `POSTGRES_PASSWORD` e o core requer
`JWT_SECRET`. Passe valores de desenvolvimento no ambiente da sessão; não versione
`.env` ou segredos. Consulte [subida e limpeza do stack](../operations/local-stack.md)
para as etapas e cuidados com volumes persistentes.

## Como seguir uma alteração

1. Comece no contrato HTTP ou evento e identifique o consumidor e o produtor.
2. Localize o estado persistido e sua migration, quando houver.
3. Trace a publicação assíncrona até a outbox ou o worker, sem assumir entrega
   exatamente uma vez.
4. Execute a verificação local do módulo e confira na matriz se a mesma suíte existe
   no CI.
5. Mantenha exemplos e referências compatíveis com o código; esta documentação
   não torna um endpoint estável nem substitui a validação dos contratos.

Para os caminhos principais, consulte:

- [PIX MED: estado, evidência e conciliação](../flows/pix-med-evidence.md)
- [Autorização e liquidação CARD](../flows/card-authorization-settlement.md)
- [Eventos de ciclo de vida da sessão](../flows/session-lifecycle.md)
- [Migrations Flyway V26–V35](../database/flyway-v26-v35.md)
- [Limitações locais verificadas](../operations/codespace-checklist.md)

## Roteiro por tipo de mudança

### Rota pública ou cabeçalho

Comece por `api-gateway/config/gateway-routes.yml` para o `Path` e o
`StripPrefix`; depois leia `GatewayMetadataFilter`,
`GatewayIdempotencyFilter` e `GatewayShardRoutingFilter`. A decisão de shard é
um contrato HTTP validado, não um valor confiável recebido do cliente.

```bash
mvn -f api-gateway/pom.xml test
```

O core e o gateway são processos separados no Compose mesmo quando seus
destinos apontam ao mesmo container local.

### Estado financeiro ou mudança de schema

Localize primeiro o controller e serviço de domínio, depois o repositório e a
migration. Verifique se saldo, transação, lançamento contábil, chave idempotente
e outbox permanecem na mesma fronteira transacional. A migration pode introduzir
colunas opcionais para ler registros históricos, mas o contrato precisa validar
as combinações incompletas.

Para pagamentos e liquidação, diferencie:

- a operação financeira persistida no core;
- o evento de outbox gravado junto à operação;
- o consumer downstream, que pode receber reentrega;
- o relatório analítico, que não é a fonte do saldo do cliente.

Consulte os detalhes de [PIX MED](../flows/pix-med-evidence.md),
[CARD](../flows/card-authorization-settlement.md) e
[V26–V35](../database/flyway-v26-v35.md).

### Feed e histórico no cliente

Os clientes Android, iOS e web não chamam o mesmo controller de extrato:
todos carregam a visão agregada do BFF. A lista é limitada e alguns filtros são
locais à tela. Para histórico paginado de devoluções, siga o BFF até
`PixDevolucaoController` e confirme o tamanho de página em ambos os lados.

Antes de tratar um filtro vazio como ausência de dados, confira o limite de itens
da resposta e se a UI solicita uma nova chamada. O web app não solicita página
adicional quando aplica busca, conta ou período localmente.

### Reconciliação e evidências

`worker-conciliacao` e `data-pipelines` têm implementações distintas. O primeiro
contém consumidores Java/Python para os lotes existentes; o segundo prepara
relatórios ETL e jobs Scala. `aws-s3` produz arquivo/manifest local com chave
compatível com o prefixo de retenção, e o core valida o pointer antes de persistir
uma reconciliação. Não assuma que o gerador local fez upload remoto.

Quando um relatório não fechar, compare na mesma data de referência:

1. digest de entrada e digest de origem;
2. contagem/volume esperado e observado;
3. chave e SHA-256 do objeto, se presentes;
4. estado persistido e ID de evento outbox.

Um estado divergente é dado de reconciliação explícito; não deve ser convertido
em “reconciliado” por arredondamento ou por ausência de linhas.

### Sessões e mensageria

O worker em `apache-kafka` é independente da outbox do core. O evento de sessão
é aplicado a um snapshot DynamoDB por chave e sua métricas são agregadas em
memória pelo componente Alexandria. A tabela e o consumidor local são
configurados no perfil `local-data`; o TTL não equivale a exclusão imediata.

Para investigar reentrega:

```bash
mvn -f apache-kafka/pom.xml test
docker compose --profile local-data -f infra/docker-compose.yml config
```

Compare versão, `eventId`, estado e timestamps antes de classificar uma
reentrega como duplicata. Uma versão antiga é stale; mesma versão com conteúdo
divergente é conflito.

## Separação entre build local e verificação remota

O comando local pode executar mais ou menos do que o CI:

- `verify` do core é o único job Maven que inclui o build-helper dos domínios.
- `mvn -f credit-card-domain/pom.xml verify` e `mvn -f pix-domain/pom.xml verify`
  exercitam POMs e testes próprios que o job `core` não invoca como projetos.
- A suíte Python top-level de ETL não é a mesma que
  `data-pipelines/conciliacao-py`, coberta pelo job `python`.
- `npm test` não é chamado pelo job web; o CI só gera o bundle.
- O job Android compila `assembleDebug`; o job iOS compila o scheme. Consulte a
  [tabela de cobertura](../operations/ci-coverage.md) para o comando remoto real.

Para alterações somente em documentação, não há teste unitário de aplicação a
executar. Valide links relativos, diff whitespace e claims contra os arquivos
citados; para mudanças de código, execute a suíte do módulo afetado antes do
push.

## Diagnóstico guiado

| Sintoma | Primeiro ponto de inspeção | Verificação útil |
| --- | --- | --- |
| Caminho retorna 404 ou chega com prefixo inesperado | `gateway-routes.yml` e controller do destino | teste `GatewayRoutesTest` e teste do controller correspondente |
| Request ID não correlaciona com o cliente | `GatewayMetadataFilter` | confirme o `X-Request-ID` de resposta; a entrada é substituída |
| Chamada financeira repetida após timeout | filtro da borda e serviço do core | reutilize a chave da solicitação e procure persistência idempotente no domínio |
| Histórico PIX chega truncado no mobile | `MobileFeedService` e controller de devolução | confira página, total opcional e limite de itens do feed |
| Linha de liquidação aparece divergente | batch, evento e linha de reconciliação | compare source/input digest, trilho, contagem, volume e outbox ID |
| Sessão fica stale ou em conflito | processor Kafka e item DynamoDB | compare versão, event ID, estado e timestamps |
| Serviço Compose reinicia sem conexão | `infra/docker-compose.yml` e preflight | confira variáveis obrigatórias e condição `healthcheck` da dependência |

Os testes podem ser executados isoladamente sem iniciar infraestrutura quando
usam fakes ou clients mockados. Isso comprova as regras modeladas pelo teste,
não a disponibilidade de PostgreSQL, Kafka, AWS, SMTP ou do router em uma
execução distribuída.

## Origem e precisão das informações

Os limites e nomes de contrato nesta documentação foram conferidos no código e
nas migrations presentes durante a atualização. As instruções do Compose
descrevem um ambiente de desenvolvimento, enquanto `iac-definitions/terraform`
descreve recursos AWS distintos; não infira paridade entre esses dois ambientes.

As pastas `aws-s3`, `datomic`, `dynamodb` e `scripts-db` não são todas serviços
deployáveis. Elas reúnem validadores, schemas, adapters ou operações. O nome do
diretório não garante que um SDK/cloud account seja necessário para rodar seu
teste unitário.

Os clientes guardam responsabilidades diferentes: a web filtra o snapshot já
recebido, Android valida os campos que exibe e iOS verifica relações entre
contas/transações e soma de saldos. Uma mudança no DTO do BFF deve ser comparada
com os três, mesmo que só um dos jobs esteja sendo executado localmente.

## Checklist de revisão entre pastas

Antes de aprovar uma alteração que atravesse mais de um diretório, confirme:

1. **Produtor e consumidor:** ambos leem o mesmo nome, unidade, escala e regra
   de nulidade do campo.
2. **Compatibilidade:** payload legado sem campos recém-adicionados continua
   distinguível de um payload incompleto inválido.
3. **Persistência:** migrations preservam linhas antigas e constraints não
   aceitam combinações parciais de chave/hash/digest.
4. **Replay:** o consumidor identifica duplicata, evento obsoleto e conflito
   sem aplicar duas vezes o mesmo efeito financeiro.
5. **Outbox:** o evento e o estado relacional têm vínculo rastreável; publicação
   posterior não é tratada como confirmação de consumo.
6. **Arredondamento:** valores em centavos permanecem exatos ao cruzar JSON,
   `BigDecimal`, `Decimal` Python ou `Decimal` Swift.
7. **Página e ordenação:** cursor/página começa no valor documentado, limite
   máximo é aplicado no servidor e desempate determinístico é mantido.
8. **Cobertura:** registre a suíte local executada e confira se há job remoto
   equivalente, sem generalizar o resultado de outro módulo.

## Como localizar o ponto de falha

Uma chamada de cliente passa pelo gateway e pode terminar no BFF ou no core.
Comece pelo `X-Gateway-Route` de resposta; em seguida verifique o destino
configurado, o status final e o request ID gerado. Se a rota for ledger e o
roteamento por shard estiver ativo, confirme também o tenant e a geração obtida
do router.

Uma divergência de liquidação deve ser investigada a partir do identificador de
lote/reconciliação, não pelo total exibido no feed. O lote carrega digest de
origem; linhas guardam trilho e resultado. PIX MED tem referência a objeto
opcional em V35; sua ausência em registros anteriores é compatível, mas não
autoriza preencher o hash a partir de um objeto não verificado.

Para status de sessão, compare `version` e `lastEventId` no item de snapshot e
os contadores recentes de aplicados, duplicados, stale e conflitos. O agregado
de Alexandria não é persistido entre reinícios do worker.

Se uma suíte unitária passa e a topologia falha, verifique as dependências
externas separadamente: healthcheck do Postgres/Kafka, readiness de
DynamoDB Local, variáveis exigidas pelo Compose e rota do shard-router. Os testes
unitários não substituem esse diagnóstico de integração.

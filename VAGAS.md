[![DOI](https://zenodo.org/badge/DOI/10.5281/zenodo.24866437.svg)](https://doi.org/10.5281/zenodo.24866437)

# Vagas e Áreas de Colaboração

Você tem uma profissão em TI (ou está estudando para ter uma), chegou ao repositório e não sabe por onde começar? Este guia é para você.

Aqui estão as áreas em que a **Evolution Bank Corp.** precisa de gente, o que cada profissional pode fazer no projeto, **em quais pastas atuar** e uma **primeira contribuição sugerida** para quebrar o gelo.

> A Evolution Bank Corp. é uma instituição financeira **fictícia**: um laboratório de engenharia de software. Não há salário nem contratação real. O que existe é experiência prática em um sistema grande, com os problemas de um sistema bancário de verdade. Para entender a metodologia, leia o [CONCEPT.md](CONCEPT.md).

---

## Índice

* [Antes de começar](#antes-de-começar)
* [Mapa do repositório](#mapa-do-repositório)
* **[1. Desenvolvimento](#1-desenvolvimento)**
  * [1.1 Back-end Java](#11-back-end-java)
  * [1.2 Back-end Python](#12-back-end-python)
  * [1.3 Front-end Web](#13-front-end-web)
  * [1.4 Android](#14-android)
  * [1.5 iOS](#15-ios)
  * [1.6 BFF Mobile e Server-Driven UI](#16-bff-mobile-e-server-driven-ui)
  * [1.7 Full-Stack](#17-full-stack)
  * [1.8 Mensageria e Integrações](#18-mensageria-e-integrações)
* **[2. Infraestrutura e Cloud](#2-infraestrutura-e-cloud)**
  * [2.1 DevOps e Integração Contínua](#21-devops-e-integração-contínua)
  * [2.2 Cloud e Infraestrutura como Código](#22-cloud-e-infraestrutura-como-código)
  * [2.3 SRE e Observabilidade](#23-sre-e-observabilidade)
  * [2.4 Sistemas e Redes](#24-sistemas-e-redes)
* **[3. Dados](#3-dados)**
  * [3.1 Banco de Dados (DBA)](#31-banco-de-dados-dba)
  * [3.2 Engenharia de Dados](#32-engenharia-de-dados)
  * [3.3 Análise de Dados e BI](#33-análise-de-dados-e-bi)
  * [3.4 Ciência de Dados e Machine Learning](#34-ciência-de-dados-e-machine-learning)
* **[4. Segurança](#4-segurança)**
  * [4.1 Segurança de Aplicações (AppSec)](#41-segurança-de-aplicações-appsec)
  * [4.2 Segurança Ofensiva (Pentest)](#42-segurança-ofensiva-pentest)
  * [4.3 Segurança Defensiva, Forense e Resposta a Incidentes](#43-segurança-defensiva-forense-e-resposta-a-incidentes)
  * [4.4 Governança, Risco e Conformidade (GRC)](#44-governança-risco-e-conformidade-grc)
* **[5. Qualidade e Testes](#5-qualidade-e-testes)**
  * [5.1 QA e Planejamento de Testes](#51-qa-e-planejamento-de-testes)
  * [5.2 Automação de Testes](#52-automação-de-testes)
  * [5.3 Testes Manuais e Exploratórios](#53-testes-manuais-e-exploratórios)
  * [5.4 Testes de Performance](#54-testes-de-performance)
* **[6. Design e Produto](#6-design-e-produto)**
  * [6.1 UI Design](#61-ui-design)
  * [6.2 UX Design e Pesquisa](#62-ux-design-e-pesquisa)
  * [6.3 UX Writing](#63-ux-writing)
  * [6.4 Acessibilidade](#64-acessibilidade)
  * [6.5 Gestão de Produto](#65-gestão-de-produto)
* **[7. Arquitetura, Negócio e Gestão](#7-arquitetura-negócio-e-gestão)**
  * [7.1 Arquitetura de Software](#71-arquitetura-de-software)
  * [7.2 Análise de Sistemas e Requisitos](#72-análise-de-sistemas-e-requisitos)
  * [7.3 Especialista em Negócio Financeiro](#73-especialista-em-negócio-financeiro)
  * [7.4 Gestão de Projetos e Agilidade](#74-gestão-de-projetos-e-agilidade)
  * [7.5 Governança de TI](#75-governança-de-ti)
* **[8. Documentação, Comunidade e Ensino](#8-documentação-comunidade-e-ensino)**
  * [8.1 Redação Técnica](#81-redação-técnica)
  * [8.2 Suporte Técnico e Triagem de Issues](#82-suporte-técnico-e-triagem-de-issues)
  * [8.3 Revisão de Código e Mentoria](#83-revisão-de-código-e-mentoria)
  * [8.4 Ensino e Pesquisa Acadêmica](#84-ensino-e-pesquisa-acadêmica)
* [9. Áreas fora do escopo atual](#9-áreas-fora-do-escopo-atual)
* [Não encontrou sua área?](#não-encontrou-sua-área)

---

## Antes de começar

Qualquer que seja a sua área, faça isto primeiro:

1. **Leia o [CONCEPT.md](CONCEPT.md).** Ele explica que o código foi construído de propósito com falta de comentários, estilos misturados, dívida técnica e falhas silenciosas. Encontrar e corrigir esses problemas é justamente o trabalho.
2. **Leia o [CONTRIBUTING.md](CONTRIBUTING.md).** Ele define o fluxo (Fork, branch, Pull Request), os padrões de código, a segurança e os critérios de revisão.
3. **Leia a documentação em `docs/`**, principalmente `docs/architecture/README.md` e `docs/api/README.md`.
4. **Abra uma issue antes de começar algo grande**, descrevendo o que você pretende fazer. Isso evita trabalho duplicado e alinha a expectativa com os mantenedores.
5. **Mantenha o Pull Request pequeno e focado.** Uma contribuição, um assunto.

### Regra importante: sem IA generativa

Conforme a seção 1.1 do [CONTRIBUTING.md](CONTRIBUTING.md), **é proibido usar LLMs e assistentes de IA generativa** (ChatGPT, Claude, Gemini, Copilot, Cursor e similares) nas contribuições de colaboradores externos. Pull Requests com indícios de código gerado por IA são rejeitados imediatamente. Você deve conseguir explicar cada linha que enviar.

Isso vale para **como** você produz a contribuição. Trabalhar **com** modelos de Machine Learning como assunto (por exemplo, o modelo de detecção de fraude) continua permitido, desde que o seu trabalho seja autoral.

---

## Mapa do repositório

Use esta tabela para saber onde cada coisa mora.

| Pasta | O que é |
| --- | --- |
| `api-gateway/` | Ponto de entrada HTTP; roteia para ledger, PIX, crédito e BFF |
| `core-banking-domain/` | Ledger (contas, transações, contabilidade), boletos/TED e caixinhas/investimentos |
| `pix-domain/` | Chaves PIX, motor de transferência e conector SPI |
| `credit-card-domain/` | Autorização, limites, faturas e gateway de bandeira |
| `risk-fraud-compliance/` | Detecção de fraude, AML, KYC e relatórios regulatórios (Bacen) |
| `bff-mobile/` e `server-driven-ui/` | Camada de integração para os apps e renderização de telas guiada pelo servidor |
| `web-app/` | Aplicação web (React) |
| `app-android/` e `app-ios/` | Aplicativos móveis |
| `data-pipelines/` | Conciliação, ETL regulatório e jobs Spark |
| `worker-conciliacao/` e `worker-notificacao/` | Processamentos assíncronos |
| `shard-router/` | Roteamento de dados por shard e por tenant |
| `apache-kafka/` | Configuração da mensageria |
| `scripts-db/`, `datomic/`, `dynamodb/` | Scripts e esquemas de bancos de dados |
| `iac-definitions/`, `aws-s3/`, `infra/` | Terraform, políticas de nuvem e `docker-compose` |
| `alexandria-observability/` | Dashboards de métricas |
| `.github/` | Pipeline de CI e instruções de automação |
| `docs/` | Documentação técnica |

> Alguns domínios estão mais avançados que outros, e há pastas com pouco código. Isso é intencional e é terreno aberto para você construir.

---

## 1. Desenvolvimento

### 1.1 Back-end Java

**O que você faz aqui:** evolui as regras de negócio dos serviços principais: contas, transações, PIX, cartões e gateway. Corrige bugs, refatora código complexo sem quebrar o que já funciona e cobre o comportamento com testes.

**Onde atuar:** `core-banking-domain/`, `pix-domain/`, `credit-card-domain/`, `api-gateway/`, `worker-notificacao/`, `worker-conciliacao/`.

**Como colaborar:** o projeto usa Java 17, Spring Boot e Maven. Rode `mvn clean verify` na pasta do módulo antes de abrir o PR. Respeite as regras de integridade financeira da seção 4.3 do CONTRIBUTING: atomicidade, idempotência e prevenção de transações duplicadas.

**Primeira contribuição sugerida:** escolha uma classe de regra de negócio sem teste, escreva um teste que descreva o comportamento atual e, se achar um bug, abra uma issue antes de corrigir.

### 1.2 Back-end Python

**O que você faz aqui:** trabalha nos componentes Python: pontuação de fraude, varredura de AML, conciliação, ETL regulatório, BFF e dispatcher de notificações.

**Onde atuar:** `risk-fraud-compliance/`, `data-pipelines/conciliacao-py/`, `bff-mobile/`, `worker-conciliacao/`, `worker-notificacao/`, `shard-router/src/*.py`.

**Como colaborar:** siga as dependências do módulo (por exemplo, `requirements.txt`) e rode os testes com `pytest`, como faz o CI.

**Primeira contribuição sugerida:** leia `fraud_scoring_engine.py` ou `conciliador.py`, procure casos de borda sem teste (valores nulos, duplicidades, arredondamento de dinheiro) e adicione os testes que faltam.

### 1.3 Front-end Web

**O que você faz aqui:** constrói e melhora a experiência web do banco: extrato, saldo, navegação e consumo da API.

**Onde atuar:** `web-app/` (React, servido por Nginx via Docker).

**Como colaborar:** consuma a API pelo gateway, conforme `docs/api/README.md`. Trate estados de carregamento, erro e paginação, e nunca coloque credenciais no código.

**Primeira contribuição sugerida:** revise `web-app/src/Extrato.jsx` e `api.js`: tratamento de erros, paginação e formatação de valores monetários costumam render boas melhorias.

### 1.4 Android

**O que você faz aqui:** cria o aplicativo Android do banco. O módulo hoje tem a configuração de build Gradle (Kotlin DSL), mas **ainda não tem código-fonte**, então é uma área onde você constrói do zero.

**Onde atuar:** `app-android/`.

**Como colaborar:** consuma o BFF mobile (`bff-mobile/`) e siga a arquitetura que preferir, justificando a escolha no PR. Abra uma issue com a proposta antes de começar.

**Primeira contribuição sugerida:** uma tela de login e outra de extrato consumindo os contratos descritos em `docs/api/README.md`.

### 1.5 iOS

**O que você faz aqui:** evolui o aplicativo iOS, que já tem uma base em SwiftUI e um cliente de API.

**Onde atuar:** `app-ios/` (`ContentView.swift`, `EbcAPI.swift`, `EvolutionBankApp.swift`).

**Como colaborar:** alinhe os modelos com os contratos do BFF e do gateway, e trate erros de rede e sessão expirada.

**Primeira contribuição sugerida:** revisar o `EbcAPI.swift` (tratamento de erros, tipos de dinheiro, autenticação) e adicionar testes unitários do cliente.

### 1.6 BFF Mobile e Server-Driven UI

**O que você faz aqui:** trabalha na camada que monta as respostas pensadas para os apps e na renderização de telas dirigida pelo servidor.

**Onde atuar:** `bff-mobile/`, `server-driven-ui/`.

**Como colaborar:** mudanças em contratos exigem compatibilidade retroativa (seção 1 do CONTRIBUTING) e versionamento. Documente o formato do payload em `docs/api/`.

**Primeira contribuição sugerida:** documentar o contrato do payload de tela (`sdui_payload_builder.py` e `ScreenRenderer.java`) e cobrir o comportamento com testes.

### 1.7 Full-Stack

**O que você faz aqui:** atravessa as camadas: de uma tela no web-app até o endpoint do gateway e o serviço que atende a chamada.

**Onde atuar:** `web-app/`, `api-gateway/`, `core-banking-domain/`.

**Como colaborar:** é o perfil ideal para funcionalidades ponta a ponta, como um novo filtro de extrato. Descreva no PR cada camada tocada e rode os testes de todas elas.

**Primeira contribuição sugerida:** implementar de ponta a ponta um filtro de extrato por período, usando o fluxo documentado em `docs/architecture/README.md`.

### 1.8 Mensageria e Integrações

**O que você faz aqui:** cuida da comunicação assíncrona entre domínios: eventos, consumidores, tentativas de reenvio e idempotência.

**Onde atuar:** `apache-kafka/`, `worker-notificacao/`, `worker-conciliacao/`, `credit-card-domain/card-network-gateway/`, `pix-domain/spi-connector/`.

**Como colaborar:** siga a seção 4.2 do CONTRIBUTING: contratos explícitos, tratamento de erros, prazos de resposta e rastreabilidade.

**Primeira contribuição sugerida:** mapear quais tópicos existem, quem produz e quem consome cada um, e registrar isso em `docs/architecture/`.

---

## 2. Infraestrutura e Cloud

### 2.1 DevOps e Integração Contínua

**O que você faz aqui:** automatiza build, teste e entrega, cuida dos Dockerfiles e deixa o ambiente reproduzível.

**Onde atuar:** `.github/workflows/ci.yml`, `Dockerfile` de cada serviço, `infra/docker-compose.yml`.

**Como colaborar:** o CI hoje roda alguns módulos. Ampliar a cobertura (módulos sem job, cache de dependências, análise estática) é uma contribuição valiosa.

**Primeira contribuição sugerida:** listar quais módulos não têm job no CI e abrir um PR adicionando um deles.

### 2.2 Cloud e Infraestrutura como Código

**O que você faz aqui:** descreve e organiza a infraestrutura em nuvem como código, com mínimo privilégio e sem segredos versionados.

**Onde atuar:** `iac-definitions/terraform/`, `aws-s3/`, `dynamodb/`.

**Como colaborar:** revise políticas (por exemplo, `data-lake-policy.json`), variáveis e saídas do Terraform. Qualquer credencial no repositório é um problema a ser reportado e removido.

**Primeira contribuição sugerida:** revisar as políticas do S3 e do DynamoDB sob o princípio do menor privilégio e propor ajustes.

### 2.3 SRE e Observabilidade

**O que você faz aqui:** garante que o sistema seja medido, monitorado e confiável: métricas, logs, alertas e metas de disponibilidade.

**Onde atuar:** `alexandria-observability/dashboards/`, e os pontos de log e métrica dos serviços.

**Como colaborar:** proponha dashboards, alertas e padrões de log. Lembre-se de que dados pessoais não podem aparecer em logs (seção 6 do CONTRIBUTING).

**Primeira contribuição sugerida:** a partir do dashboard `TransactionMetrics.json`, documentar o que cada painel mede e sugerir os alertas que faltam.

### 2.4 Sistemas e Redes

**O que você faz aqui:** configura servidores, proxies, portas, rede entre contêineres e a mensageria.

**Onde atuar:** `infra/docker-compose.yml`, `web-app/nginx.conf`, `apache-kafka/config/server.properties`.

**Como colaborar:** revise a configuração do ambiente local (portas, redes, volumes, variáveis de ambiente) e deixe o "como subir tudo" simples e documentado.

**Primeira contribuição sugerida:** validar se um colaborador novo consegue subir o ambiente apenas lendo a documentação e corrigir cada passo que falhar.

---

## 3. Dados

### 3.1 Banco de Dados (DBA)

**O que você faz aqui:** cuida de modelagem, índices, desempenho, integridade e manutenção dos bancos.

**Onde atuar:** `scripts-db/` (PostgreSQL), `datomic/schema/`, `dynamodb/scripts/`, `shard-router/`.

**Como colaborar:** revise consultas lentas, ausência de índices e restrições de integridade, sempre pensando em consistência financeira.

**Primeira contribuição sugerida:** analisar `scripts-db/maintenance.sql` (riscos, bloqueios, idempotência) e propor melhorias.

### 3.2 Engenharia de Dados

**O que você faz aqui:** constrói e melhora os pipelines: conciliação financeira, ETL regulatório e jobs em lote.

**Onde atuar:** `data-pipelines/` (Python e Scala/Spark), `worker-conciliacao/`.

**Como colaborar:** prefira pipelines idempotentes e reexecutáveis, com tratamento de divergências e rastreabilidade.

**Primeira contribuição sugerida:** documentar o fluxo de dados da conciliação (entrada, regras, saída) e escrever testes para divergências.

### 3.3 Análise de Dados e BI

**O que você faz aqui:** transforma os dados do sistema em indicadores e dashboards para decisão.

**Onde atuar:** `alexandria-observability/dashboards/`, `data-pipelines/`.

**Como colaborar:** defina métricas de negócio (volume e valor de transações, taxa de falha, tempo de conciliação) e proponha como calculá-las.

**Primeira contribuição sugerida:** abrir uma issue com um catálogo de métricas de negócio e a fonte de dados de cada uma.

### 3.4 Ciência de Dados e Machine Learning

**O que você faz aqui:** evolui os modelos e regras de detecção de fraude e de anomalias.

**Onde atuar:** `risk-fraud-compliance/fraud-detection-ml/`, `fraud_scoring_engine.py`, `aml_compliance_scanner.py`.

**Como colaborar:** documente dados, métricas (precisão, revocação, falsos positivos) e limitações do modelo. A regra de autoria da seção "Antes de começar" se aplica ao código que você entrega.

**Primeira contribuição sugerida:** definir um conjunto de casos de teste (transações legítimas e suspeitas) para validar o motor de pontuação atual.

---

## 4. Segurança

### 4.1 Segurança de Aplicações (AppSec)

**O que você faz aqui:** revisa o código atrás de brechas: validação de entrada, autenticação, autorização, exposição de dados e dependências vulneráveis.

**Onde atuar:** todos os serviços, com atenção a `api-gateway/`, ao filtro JWT do core e a `core-banking-domain/`.

**Como colaborar:** siga a seção 6 do CONTRIBUTING. Corrija o que puder em PRs com prefixo `security/` e explique o risco e a correção.

**Primeira contribuição sugerida:** verificar se toda rota protegida do core exige autenticação e se a titularidade da conta é validada em cada operação.

### 4.2 Segurança Ofensiva (Pentest)

**O que você faz aqui:** simula ataques para encontrar falhas antes que alguém as explore.

**Onde atuar:** o ambiente local que você mesmo subir a partir do `infra/docker-compose.yml`.

**Como colaborar:** teste **somente o seu próprio ambiente local**, nunca sistemas de terceiros. Relate achados em uma issue com passos de reprodução, impacto e sugestão de correção, sem dados reais.

**Primeira contribuição sugerida:** propor um `SECURITY.md` com o processo de reporte de vulnerabilidades, caso ainda não exista, e testar enumeração de contas e abuso de paginação no extrato.

### 4.3 Segurança Defensiva, Forense e Resposta a Incidentes

**O que você faz aqui:** pensa em detecção e resposta: o que registrar, como investigar e como reconstruir o que aconteceu em um incidente. Faz também a análise forense de falhas silenciosas.

**Onde atuar:** logs e auditoria dos serviços, `risk-fraud-compliance/`, `alexandria-observability/`.

**Como colaborar:** proponha eventos de auditoria, regras de alerta e roteiros de investigação ("playbooks"). Rastreabilidade das operações é requisito do projeto (seção 4.2 e 4.3 do CONTRIBUTING).

**Primeira contribuição sugerida:** escrever um playbook de "transação duplicada" ou "divergência de saldo" com o passo a passo de investigação.

### 4.4 Governança, Risco e Conformidade (GRC)

**O que você faz aqui:** garante que o projeto trate bem dados pessoais e dialogue com as exigências regulatórias (LGPD, normas do Banco Central, AML e KYC).

**Onde atuar:** `risk-fraud-compliance/` (AML, KYC, relatórios do Bacen), `docs/`.

**Como colaborar:** mapeie quais dados pessoais existem, onde ficam e como são protegidos, e confira se aparecem em logs ou respostas públicas.

**Primeira contribuição sugerida:** produzir um inventário de dados pessoais tratados pelo sistema (o que, onde, por quê, por quanto tempo).

---

## 5. Qualidade e Testes

### 5.1 QA e Planejamento de Testes

**O que você faz aqui:** define a estratégia de testes: o que testar, com que tipo de teste (unitário, integração, API, segurança, regressão) e quais riscos priorizar.

**Onde atuar:** todo o repositório; veja a seção 7 do CONTRIBUTING.

**Como colaborar:** identifique áreas críticas sem cobertura (pagamentos, saldo, limites) e proponha um plano.

**Primeira contribuição sugerida:** uma matriz de cobertura por domínio, apontando onde há e onde não há testes.

### 5.2 Automação de Testes

**O que você faz aqui:** escreve testes automatizados e os integra ao CI.

**Onde atuar:** pastas `test/` de cada módulo, arquivos `test_*.py`, `.github/workflows/ci.yml`.

**Como colaborar:** testes devem validar comportamento, não repetir a implementação.

**Primeira contribuição sugerida:** adicionar testes de API para o extrato paginado (limites de `page` e `size`, conta de outro titular), conforme `docs/api/README.md`.

### 5.3 Testes Manuais e Exploratórios

**O que você faz aqui:** usa o sistema como um usuário, procura comportamentos estranhos e documenta cada bug com clareza.

**Onde atuar:** o ambiente local e o `web-app/`.

**Como colaborar:** como o legado foi criado com falhas silenciosas, relatos bem escritos são muito valiosos. Abra uma issue por bug, com passos para reproduzir, resultado esperado e obtido.

**Primeira contribuição sugerida:** subir o ambiente, percorrer os fluxos principais e relatar tudo que parecer errado, mesmo que pequeno.

### 5.4 Testes de Performance

**O que você faz aqui:** mede como o sistema se comporta sob carga e procura gargalos.

**Onde atuar:** `api-gateway/`, extrato e transações no `core-banking-domain/`, `data-pipelines/`.

**Como colaborar:** registre o cenário, a carga, a métrica e o resultado, de forma que outra pessoa consiga repetir.

**Primeira contribuição sugerida:** um roteiro de carga para a consulta de extrato, com resultado e hipóteses de gargalo.

---

## 6. Design e Produto

### 6.1 UI Design

**O que você faz aqui:** define a identidade visual das telas: cores, tipografia, componentes e consistência.

**Onde atuar:** `web-app/`, `assets/`, telas de `app-ios/` e `app-android/`.

**Como colaborar:** entregue protótipos (por exemplo, links do Figma) em uma issue e, se souber, implemente o CSS dos componentes.

**Primeira contribuição sugerida:** propor um guia de estilo (paleta, tipografia, componentes) a partir da identidade já presente em `README.md` e `assets/`.

### 6.2 UX Design e Pesquisa

**O que você faz aqui:** desenha fluxos e investiga como as pessoas usam (ou usariam) o banco.

**Onde atuar:** os fluxos de extrato, PIX e cartões.

**Como colaborar:** mapeie jornadas, aponte pontos de atrito e proponha melhorias em uma issue com esboço ou fluxograma.

**Primeira contribuição sugerida:** a jornada "fazer um PIX" em passos, com os problemas de usabilidade que você identificar.

### 6.3 UX Writing

**O que você faz aqui:** escreve os textos da interface: botões, mensagens de erro, confirmações e avisos.

**Onde atuar:** `web-app/`, mensagens de erro das APIs, textos das notificações em `worker-notificacao/`.

**Como colaborar:** em um sistema financeiro, clareza evita erro e medo. Revise mensagens técnicas demais e proponha alternativas.

**Primeira contribuição sugerida:** reescrever as mensagens de erro mais comuns e as notificações por e-mail em uma linguagem clara.

### 6.4 Acessibilidade

**O que você faz aqui:** garante que pessoas com deficiência consigam usar o banco: contraste, navegação por teclado, leitores de tela e tamanhos de fonte.

**Onde atuar:** `web-app/`, apps móveis.

**Como colaborar:** audite as telas com base nas diretrizes WCAG e abra issues com cada problema e a correção sugerida.

**Primeira contribuição sugerida:** uma auditoria de acessibilidade da tela de extrato.

### 6.5 Gestão de Produto

**O que você faz aqui:** define prioridades, escreve histórias de usuário e organiza o que entra no roadmap (Product Manager / Product Owner).

**Onde atuar:** issues e Projects do GitHub, `docs/`.

**Como colaborar:** transforme ideias soltas em issues claras, com problema, critério de aceite e prioridade.

**Primeira contribuição sugerida:** montar um backlog inicial organizado por domínio (PIX, cartões, conta, risco).

---

## 7. Arquitetura, Negócio e Gestão

### 7.1 Arquitetura de Software

**O que você faz aqui:** cuida da estrutura de alto nível: limites entre domínios, contratos, escalabilidade e decisões técnicas.

**Onde atuar:** `docs/architecture/`, e a forma como os domínios se integram (por exemplo, o ledger agrega fontes de outros domínios no build).

**Como colaborar:** registre decisões importantes seguindo a seção 10 do CONTRIBUTING: contexto, problema, alternativas, decisão e consequências.

**Primeira contribuição sugerida:** um diagrama da arquitetura atual (como ela **é**, não como deveria ser) e um registro de decisão apontando os principais pontos de acoplamento.

### 7.2 Análise de Sistemas e Requisitos

**O que você faz aqui:** traduz regras de negócio em especificações claras e confere se o sistema faz o que deveria.

**Onde atuar:** `docs/`, e as regras codificadas nos domínios.

**Como colaborar:** documente regras, exceções e critérios de aceite, e aponte onde o código diverge da regra.

**Primeira contribuição sugerida:** descrever as regras de negócio de limite de cartão ou de validação de PIX, e comparar com o que o código faz.

### 7.3 Especialista em Negócio Financeiro

**O que você faz aqui:** traz conhecimento de bancos, contabilidade, meios de pagamento e regulação. Não precisa programar: você valida se as regras fazem sentido no mundo real.

**Onde atuar:** `pix-domain/`, `credit-card-domain/`, `core-banking-domain/` (ledger contábil, boletos e TED), `risk-fraud-compliance/`.

**Como colaborar:** revise as regras e abra issues quando algo contrariar uma prática real (por exemplo, lançamentos contábeis, arredondamento, limites, prazos de liquidação).

**Primeira contribuição sugerida:** revisar as regras do ledger e dizer onde o comportamento não condiz com a contabilidade.

### 7.4 Gestão de Projetos e Agilidade

**O que você faz aqui:** organiza o trabalho: marcos, issues, quadros Kanban e ritmo de entrega (Scrum Master, Agile Coach, gerente de projetos).

**Onde atuar:** issues, Projects, milestones e labels do GitHub.

**Como colaborar:** padronize labels (por domínio e por tipo), crie marcos alinhados às fases do projeto e mantenha o quadro atualizado.

**Primeira contribuição sugerida:** propor um conjunto de labels e um quadro Kanban para o repositório.

### 7.5 Governança de TI

**O que você faz aqui:** garante que as decisões técnicas sigam processos claros de mudança, risco e responsabilidade (ITIL, COBIT).

**Onde atuar:** `docs/`, fluxo de revisão e de mudanças.

**Como colaborar:** proponha processos leves de gestão de mudança, incidentes e releases adequados a um laboratório.

**Primeira contribuição sugerida:** um modelo de relatório pós-incidente ("post-mortem") para os problemas encontrados na manutenção.

---

## 8. Documentação, Comunidade e Ensino

### 8.1 Redação Técnica

**O que você faz aqui:** escreve e mantém a documentação: guias, diagramas, exemplos e referências de API.

**Onde atuar:** `docs/`, `README.md`, documentação por módulo.

**Como colaborar:** a documentação é organizada por assunto, sem duplicar informação (seção 10 do CONTRIBUTING). Documente o que o sistema **faz hoje**, de forma verificável.

**Primeira contribuição sugerida:** ampliar `docs/api/README.md` com os endpoints que ainda não estão documentados.

### 8.2 Suporte Técnico e Triagem de Issues

**O que você faz aqui:** ajuda quem chega: reproduz problemas de ambiente, organiza issues, pede informações que faltam e orienta novos colaboradores.

**Onde atuar:** issues e discussões do repositório.

**Como colaborar:** tente reproduzir os problemas relatados, rotule as issues e escreva respostas claras.

**Primeira contribuição sugerida:** seguir o passo a passo de instalação como um iniciante e relatar cada ponto de confusão.

### 8.3 Revisão de Código e Mentoria

**O que você faz aqui:** com experiência sênior, revisa Pull Requests e orienta quem está começando.

**Onde atuar:** Pull Requests abertos.

**Como colaborar:** comente de forma técnica e respeitosa, com base nos critérios da seção 9 do CONTRIBUTING.

**Primeira contribuição sugerida:** revisar um PR aberto, comentando segurança, integridade financeira e testes.

### 8.4 Ensino e Pesquisa Acadêmica

**O que você faz aqui:** usa o laboratório em sala de aula ou em pesquisa sobre manutenção de software legado e a metodologia SLE.

**Onde atuar:** [CONCEPT.md](CONCEPT.md), e o repositório inteiro como objeto de estudo.

**Como colaborar:** cite a metodologia conforme o `CITATION.cff`, mantendo a atribuição prevista na licença CC BY 4.0. Relatos de uso e resultados são muito bem-vindos em uma issue.

**Primeira contribuição sugerida:** propor um roteiro de atividade para uma disciplina (por exemplo, "encontre e corrija um bug silencioso no ledger").

---

## 9. Áreas fora do escopo atual

Algumas áreas de TI não têm encaixe natural em um banco digital e **não são prioridade agora**. Isso não é um julgamento sobre a área: é uma questão de escopo.

| Área | Por que não está no escopo |
| --- | --- |
| Desenvolvimento de games | Não há componente de jogo ou gráfico em tempo real no produto |
| Sistemas embarcados e IoT | O banco não depende de hardware ou sensores |
| E-commerce e CMS (WordPress, Shopify) | O produto não é uma loja virtual |
| ERP e CRM (SAP, TOTVS, Salesforce) | O banco é um sistema próprio, e não uma implantação de sistema de gestão pronto |
| RPA | Processos são automatizados via código e pipelines, não por robôs de interface |
| Low-code e No-code | O projeto é, de propósito, código-fonte tradicional |
| Telecomunicações e VoIP | Sem relação direta com os domínios atuais |
| Mainframe (COBOL, JCL) | Bancos reais usam, mas o legado deste projeto é em Java, Python e Scala |

Se você acha que a sua área pode agregar de forma concreta, **abra uma issue com a proposta**. Ela será avaliada caso a caso.

---

## Não encontrou sua área?

Não tem problema. Faça assim:

1. Escolha a área mais próxima do que você faz.
2. Abra uma issue contando sua profissão e o que gostaria de fazer.
3. Procure issues com a label `good first issue`, quando houver, ou comece por uma das "primeiras contribuições sugeridas" acima.

Todo conhecimento ajuda um laboratório que simula uma empresa real, e empresas reais precisam de gente de todas as áreas.

---

**Evolution Bank Corp.**

*Confiança. Tecnologia. Evolução.*

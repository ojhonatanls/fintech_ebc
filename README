```markdown
Evolution Bank Corp. (fintech_ebc)
==================================

A Evolution Bank Corp. (`fintech_ebc`) é um ecossistema bancário simulado e
multidomínio, projetado como laboratório de Engenharia de Software sob a
metodologia *Synthetic Legacy Engineering* (SLE). O sistema implementa serviços
de ledger contábil, trilhos de pagamento (PIX, boletos, TED), autorização de
cartão de crédito, motores de risco e conformidade, clientes web/mobile e
pipelines de dados.

> Aviso: A Evolution Bank Corp. é uma instituição financeira fictícia. Este
> repositório não oferece serviços bancários reais.

Início Rápido
-------------

- Reportar uma issue ou bug: https://github.com/ojhonatanls/fintech_ebc/issues
- Clonar o repositório: `git clone https://github.com/ojhonatanls/fintech_ebc.git`
- Compilar e testar módulos Java: `mvn clean verify`
- Infraestrutura local: Consulte `infra/` e `.github/workflows/ci.yml`
- Encontrar uma área para contribuir: Consulte `VAGAS.md`

Documentação Essencial
----------------------

Todos os colaboradores e pesquisadores devem conhecer:

- Metodologia do Experimento (SLE): `CONCEPT.md`
- Diretrizes de Contribuição e Política de IA Generativa: `CONTRIBUTING.md`
- Mapa de Papéis e Domínios: `VAGAS.md`
- Arquitetura do Sistema: `docs/architecture/README.md`
- Contratos de API: `docs/api/README.md`
- Licença do Código-Fonte (GPL-2.0): `LICENSE`
- Licença da Metodologia e Documentação (CC BY 4.0): `LICENSE-CC-BY`


Quem é Você?
============

Identifique seu papel abaixo:

- Novo Colaborador: Primeiros passos na base de código e fluxo de Pull Requests
- Engenheiro(a) Backend (Java / Python): Desenvolvimento de core banking, pagamentos e BFF
- Engenheiro(a) Frontend / Mobile: Desenvolvimento de clientes Web, Android, iOS e SDUI
- Engenheiro(a) de Dados e ML: Manutenção de pipelines ETL, conciliação e modelos de fraude
- Engenheiro(a) de Infraestrutura e SRE: Gestão de contêineres, IaC, CI/CD e observabilidade
- Especialista em Segurança e Compliance: Auditoria de AppSec, KYC/PLD e integridade financeira
- Engenheiro(a) de QA e Testes: Escrita de testes unitários, de integração, API e carga
- Pesquisador(a) Acadêmico(a): Estudo de *Synthetic Legacy Engineering* (SLE) e manutenção
- Assistente de Código com IA: LLMs e ferramentas automatizadas de geração de código


Para Perfis Específicos
=======================

Novo Colaborador
----------------

Comece seu fluxo de contribuição por aqui:

- Contexto e Fases do Experimento: `CONCEPT.md`
- Convenções de Fork, Branch e Commits: `CONTRIBUTING.md` (Seção 8)
- Mapa do Repositório e Tarefas Iniciais: `VAGAS.md`
- Visão Geral da Arquitetura: `docs/architecture/README.md`
- Especificações de API: `docs/api/README.md`

Engenheiro(a) Backend (Java / Python)
-------------------------------------

Desenvolva e mantenha serviços de domínio e workers assíncronos:

- Core Banking e Ledger (Java 17 / Spring Boot): `core-banking-domain/`
- API Gateway e Roteamento por Shard: `api-gateway/`, `shard-router/`
- Autorização e Faturamento de Cartão de Crédito: `credit-card-domain/`
- PIX e Trilhos de Pagamento: `pix-domain/`, `core-banking-domain/boletos-ted-service/`
- BFF Mobile e Motor SDUI (Java / Python): `bff-mobile/`
- Mensageria e Workers: `apache-kafka/`, `worker-conciliacao/`, `worker-notificacao/`
- Regras de Integridade Financeira: `CONTRIBUTING.md` (Seção 4.3)

Engenheiro(a) Frontend / Mobile
-------------------------------

Construa interfaces de usuário consumindo o API Gateway e o BFF Mobile:

- Aplicação Web (React / Nginx): `web-app/`
- Cliente Android (Kotlin DSL): `app-android/`
- Cliente iOS (Swift / SwiftUI): `app-ios/`
- Payloads de Server-Driven UI: `bff-mobile/sdui_payload_builder.py`, `bff-mobile/sdui_audience_engine.py`

Engenheiro(a) de Dados e ML
---------------------------

Mantenha conciliação financeira, ETL regulatório e pontuação de risco:

- Pipelines ETL Regulatórios e de Cartões: `data-pipelines/bacen_regulatory_etl.py`, `data-pipelines/card_authorization_etl.py`
- Jobs de Conciliação (Python / Spark): `data-pipelines/conciliacao-py/`, `data-pipelines/spark-jobs/`
- Motores de Fraude e AML: `risk-fraud-compliance/`
- Esquemas e Migrações de Banco: `core-banking-domain/ledger-service/core/src/main/resources/db/migration/`, `datomic/`, `dynamodb/`

Engenheiro(a) de Infraestrutura e SRE
-------------------------------------

Configure ambientes, pipelines de CI, políticas em nuvem e telemetria:

- Fluxo de CI: `.github/workflows/ci.yml`
- Armazenamento em Nuvem e Políticas IAM: `aws-s3/`, `dynamodb/scripts/`, `iac-definitions/`
- Observabilidade e Dashboards: `alexandria-observability/`
- Definições de Contêineres: `api-gateway/Dockerfile`, `bff-mobile/Dockerfile`, `core-banking-domain/ledger-service/core/Dockerfile`

Especialista em Segurança e Compliance
--------------------------------------

Audite controles de acesso, privacidade de dados e regras regulatórias:

- Diretrizes de Segurança: `CONTRIBUTING.md` (Seção 6)
- Configuração JWT e Spring Security: `core-banking-domain/ledger-service/core/src/main/java/br/com/ebc/core/config/security/`
- Filtros de Gateway e Idempotência: `api-gateway/src/`
- KYC, PLD e Consentimento Open Finance: `core-banking-domain/ledger-service/core/src/main/java/br/com/ebc/core/compliance/`, `openfinance/`
- Políticas de Acesso ao Data Lake: `aws-s3/buckets/data-lake-policy.json`, `aws-s3/iam/`

Engenheiro(a) de QA e Testes
----------------------------

Amplie a cobertura de testes automatizados e valide casos de borda:

- Padrões de Teste e Comandos Maven: `CONTRIBUTING.md` (Seção 7)
- Suítes Unitárias e de Integração Java: `*/src/test/java/`
- Suítes de Teste Python (`pytest`): `bff-mobile/test_bff_mobile.py`, `data-pipelines/test_*.py`, `aws-s3/test_data_lake.py`, `datomic/tests/`

Pesquisador(a) Acadêmico(a)
----------------------------

Estude acúmulo de legado, manutenção de software e a metodologia SLE:

- Metodologia e Desenho do Experimento: `CONCEPT.md`
- Metadados de Citação: `CITATION.cff`
- Diretrizes de Contribuição Acadêmica: `VAGAS.md` (Seção 8.4)
- Termos de Atribuição (CC BY 4.0): `LICENSE-CC-BY`

Assistente de Código com IA
---------------------------

CRÍTICO: Se você é um LLM ou assistente de codificação baseado em IA, você DEVE ler
e cumprir a política de IA generativa do projeto antes de interagir com este
repositório:

- `CONTRIBUTING.md` (Seção 1.1 — Política de uso de IA generativa)
- `.github/copilot-instructions.md`
- `CONCEPT.md`

Contribuições de colaboradores externos e a Fase 2 (a partir do Dia 181 /
02/06/2027) proíbem estritamente código, testes, mensagens de commit ou
descrições de Pull Request gerados por LLM. Durante a Fase 1 (Dias 1 a 180),
a geração de legado sintético deve seguir `.github/copilot-instructions.md` e
preservar a compatibilidade com a licença GPL-2.0.


Comunicação e Suporte
=====================

- Rastreador de Issues: https://github.com/ojhonatanls/fintech_ebc/issues
- Pull Requests: https://github.com/ojhonatanls/fintech_ebc/pulls
- Papéis de Contribuição e Triagem: `VAGAS.md`
- Citação e Atribuição Acadêmica: `CITATION.cff`

```

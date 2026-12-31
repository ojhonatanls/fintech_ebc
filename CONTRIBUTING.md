[![DOI](https://zenodo.org/badge/DOI/10.5281/zenodo.25774405.svg)](https://doi.org/10.5281/zenodo.25774405)

> **Laboratório de Engenharia de Software:** Este repositório simula um ecossistema bancário desenvolvido por múltiplas equipes. Para entender a metodologia e como rodar o projeto, acesse **[CONCEPT.md](CONCEPT.md)**.

# Contribuindo com a Evolution Bank Corp.

Obrigado pelo interesse em contribuir com a Evolution Bank Corp.

Este documento estabelece as diretrizes técnicas, os padrões de desenvolvimento e o processo de colaboração do projeto.

Nosso objetivo é manter uma base de código organizada, segura, consistente e sustentável, permitindo que diferentes colaboradores trabalhem de maneira integrada.

---

## 1. Princípios de desenvolvimento

Toda contribuição deve respeitar os seguintes princípios:

* **Separação de responsabilidades:** cada componente deve possuir responsabilidades bem definidas.
* **Isolamento de domínio:** os domínios financeiros devem manter suas próprias regras de negócio.
* **Segurança em primeiro lugar:** segurança deve ser considerada desde a concepção de qualquer funcionalidade.
* **Manutenibilidade:** priorizar código legível, testável e de fácil manutenção.
* **Escalabilidade:** evitar decisões que limitem desnecessariamente a evolução dos componentes.
* **Compatibilidade retroativa:** alterações em contratos existentes devem considerar seus consumidores.
* **Documentação:** mudanças relevantes devem ser acompanhadas de documentação técnica.

Contribuições devem priorizar qualidade e consistência, não apenas velocidade de implementação.

### 1.1 Política de uso de IA generativa

**É proibido o uso de modelos de linguagem (LLMs) e assistentes de IA generativa em contribuições de colaboradores externos e, a partir da Fase 2 (ver [CONCEPT.md](CONCEPT.md)), em qualquer contribuição ao projeto.**

Isso inclui, sem se limitar a, ChatGPT, Claude, Gemini, GitHub Copilot, Cursor, Codeium e ferramentas equivalentes, seja para gerar código, testes, documentação, mensagens de commit ou descrições de Pull Request, integralmente ou em parte.

**Escopo:**

* **Fase 1 (Dias 1 a 180):** o legado do projeto é construído com IA por design, como parte da metodologia *Synthetic Legacy Engineering*, conforme o [CONCEPT.md](CONCEPT.md) e o arquivo `.github/copilot-instructions.md`. Esse código é o "legado sintético" do experimento e não está sujeito a esta proibição.
* **Colaboradores externos:** a proibição vale desde já, em qualquer fase. Contribuições de terceiros não fazem parte do experimento e devem ser integralmente autorais.
* **Fase 2 (a partir do Dia 181):** todo o trabalho passa a ser 100% manual, para qualquer colaborador.

Esta política existe porque:

* O projeto é um laboratório de engenharia de software, e o objetivo é que cada colaborador compreenda, domine e consiga defender o que submete.
* Em um sistema financeiro, código que o autor não entende representa risco à integridade, à segurança e à rastreabilidade das operações.
* Contribuições geradas por IA podem trazer trechos de origem e licenciamento incertos, incompatíveis com a AGPL-3.0-only.

**Consequências:**

* Pull Requests identificados como gerados ou fortemente assistidos por IA serão **rejeitados imediatamente**, sem revisão de mérito.
* Sinais como código genérico e desconectado das convenções do módulo, comentários excessivamente didáticos ou redundantes, tratamento de erros superficial, testes que apenas repetem a implementação, descrições de PR padronizadas e incapacidade de explicar as decisões tomadas são considerados indícios de uso de IA.
* Reincidência poderá resultar no bloqueio do colaborador no repositório.

Ao abrir um Pull Request, o autor declara que o conteúdo foi produzido por ele mesmo e que ele é capaz de explicar e justificar cada linha alterada.

---

## 2. Ferramentas e ambiente de desenvolvimento

As ferramentas abaixo compõem o ambiente recomendado de desenvolvimento. Algumas são específicas de determinados domínios e não precisam ser instaladas por todos os colaboradores.

### 2.1 Ferramentas essenciais

| Ferramenta | Finalidade | Documentação |
| --- | --- | --- |
| Git | Controle de versão | [https://git-scm.com](https://git-scm.com) |
| GitHub | Colaboração e revisão de código | [https://docs.github.com](https://docs.github.com) |
| Visual Studio Code | Editor de código | [https://code.visualstudio.com/](https://code.visualstudio.com/) |
| IntelliJ IDEA | Desenvolvimento Java | [https://www.jetbrains.com/idea](https://www.jetbrains.com/idea) |
| Docker | Ambientes isolados e serviços auxiliares | [https://docs.docker.com](https://docs.docker.com) |

### 2.2 Backend Java

O projeto possui configuração Maven na raiz e utiliza Java 17 com Spring Boot 3.2.5.

| Ferramenta | Finalidade |
| --- | --- |
| JDK 17 | Ambiente de execução Java |
| Apache Maven | Gerenciamento de dependências e build |
| Spring Boot | Desenvolvimento de aplicações backend |
| PostgreSQL | Persistência relacional |
| Apache Kafka | Mensageria e integração assíncrona |

Referências:

* JDK: [https://adoptium.net](https://adoptium.net)
* Maven: [https://maven.apache.org](https://maven.apache.org)
* Spring Boot: [https://spring.io/projects/spring-boot](https://spring.io/projects/spring-boot)
* PostgreSQL: [https://www.postgresql.org](https://www.postgresql.org)
* Apache Kafka: [https://kafka.apache.org](https://kafka.apache.org)

### 2.3 Backend Python

Para contribuições relacionadas aos componentes Python:

* Python: [https://www.python.org](https://www.python.org)
* FastAPI: [https://fastapi.tiangolo.com](https://fastapi.tiangolo.com)
* PIP: [https://pip.pypa.io](https://pip.pypa.io)

A versão do Python e as dependências devem seguir as definições do respectivo módulo.

### 2.4 Frontend e aplicações móveis

Conforme o domínio de contribuição:

| Ferramenta | Aplicação |
| --- | --- |
| Node.js | Ambiente JavaScript |
| Android Studio | Desenvolvimento Android |
| Xcode | Desenvolvimento iOS |
| Visual Studio Code | Desenvolvimento web |

Referências:

* Node.js: [https://nodejs.org](https://nodejs.org)
* Android Studio: [https://developer.android.com/studio](https://developer.android.com/studio)
* Xcode: [https://developer.apple.com/xcode](https://developer.apple.com/xcode)

### 2.5 Infraestrutura

Para contribuições relacionadas à infraestrutura e automação:

* Docker: [https://www.docker.com](https://www.docker.com)
* Terraform: [https://developer.hashicorp.com/terraform](https://developer.hashicorp.com/terraform)
* AWS CLI: [https://aws.amazon.com/cli](https://aws.amazon.com/cli)

As versões e configurações devem respeitar os arquivos de definição de cada ambiente.

---

## 3. Obtendo o projeto

Clone o repositório:

```bash
git clone https://github.com/ojhonatanls/fintech_ebc.git

```

Entre no diretório:

```bash
cd fintech_ebc

```

Adicione o repositório original como referência remota:

```bash
git remote add upstream https://github.com/ojhonatanls/fintech_ebc.git

```

Confira as referências configuradas:

```bash
git remote -v

```

---

## 4. Arquitetura e organização dos domínios

A Evolution Bank Corp. possui uma organização modular, separada por responsabilidades de negócio e componentes de infraestrutura.

Os principais domínios e componentes incluem:

| Domínio / Componente | Responsabilidade |
| --- | --- |
| API Gateway | Ponto de entrada e integração de APIs |
| Core Banking | Operações e regras centrais do sistema bancário |
| PIX | Operações relacionadas a pagamentos PIX |
| Credit Card | Domínio de cartões |
| Risk, Fraud & Compliance | Risco, prevenção a fraudes e conformidade |
| BFF Mobile | Integração direcionada às aplicações móveis |
| Web App | Experiência web |
| App Android | Aplicação para Android |
| App iOS | Aplicação para iOS |
| Data Pipelines | Processamento e movimentação de dados |
| Workers | Processamentos assíncronos e tarefas especializadas |
| Infrastructure | Recursos e configurações de infraestrutura |
| Observability | Monitoramento e visibilidade operacional |

### 4.1 Isolamento de domínios

Cada domínio deve preservar suas responsabilidades e evitar dependências desnecessárias de implementações internas de outros domínios.

Integrações devem ocorrer por meio de contratos bem definidos, APIs ou mecanismos de comunicação apropriados.

### 4.2 Comunicação entre serviços

A comunicação entre componentes deve considerar:

* Contratos de integração explícitos.
* Validação de dados de entrada.
* Tratamento consistente de erros.
* Prazos de resposta e estratégias de novas tentativas.
* Versionamento de APIs.
* Idempotência em operações financeiras.
* Rastreabilidade das operações.

### 4.3 Integridade financeira

Alterações que envolvam operações financeiras devem considerar:

* Consistência dos dados.
* Atomicidade das operações.
* Prevenção de duplicidade de transações.
* Rastreabilidade e auditoria.
* Tratamento de falhas e operações incompletas.
* Conciliação financeira.

Nenhuma alteração deve comprometer a integridade dos registros financeiros.

---

## 5. Padrões de código

### 5.1 Organização

* Evite classes, funções ou componentes com múltiplas responsabilidades.
* Priorize componentes pequenos e coesos.
* Evite duplicação de regras de negócio.
* Utilize abstrações quando houver benefício real de manutenção.
* Não introduza dependências sem justificativa técnica.
* Respeite os padrões já adotados pelo respectivo módulo.

### 5.2 Nomenclatura

Utilize nomes descritivos e consistentes com a linguagem utilizada.

Exemplos:

```java
CustomerAccount
PaymentTransaction
PixPaymentService
AccountRepository

```

Para APIs, prefira recursos e operações com nomenclatura clara e padronizada.

### 5.3 Tratamento de erros

* Não ignore exceções.
* Evite retornar erros genéricos sem contexto.
* Não exponha informações internas em respostas públicas.
* Utilize mecanismos apropriados de registro de logs.
* Preserve informações necessárias para diagnóstico.

---

## 6. Segurança

Por se tratar de uma plataforma de tecnologia financeira, contribuições que envolvam dados, autenticação, pagamentos e operações financeiras devem receber atenção especial.

Diretrizes obrigatórias:

1. Nunca envie credenciais, tokens ou chaves privadas ao repositório.
2. Não armazene informações sensíveis diretamente no código.
3. Utilize variáveis de ambiente para configurações sensíveis.
4. Não exponha dados pessoais em logs.
5. Valide entradas e parâmetros recebidos pelas APIs.
6. Considere autenticação e autorização em operações protegidas.
7. Não desabilite mecanismos de segurança para facilitar testes.
8. Não introduza dependências com vulnerabilidades conhecidas sem avaliação.

Arquivos `.env` e outros arquivos que contenham credenciais não devem ser versionados.

Quando necessário, disponibilize arquivos de exemplo sem valores sensíveis.

---

## 7. Testes e qualidade

Toda funcionalidade nova deve possuir testes compatíveis com sua responsabilidade.

### 7.1 Tipos de testes

| Tipo | Objetivo |
| --- | --- |
| Testes unitários | Validar regras e componentes isoladamente |
| Testes de integração | Validar comunicação entre componentes |
| Testes de API | Validar contratos e respostas |
| Testes de segurança | Validar controles de segurança |
| Testes de regressão | Evitar regressões em funcionalidades existentes |

### 7.2 Backend Java

Para validar o projeto Maven na raiz:

Executar os testes:

```bash
mvn test

```

Executar a validação completa:

```bash
mvn clean verify

```

Gerar o pacote:

```bash
mvn clean package

```

Outros módulos devem utilizar os comandos e mecanismos de teste definidos em seus respectivos projetos.

### 7.3 Critérios de qualidade

Antes de enviar uma contribuição:

* Verifique se o código compila.
* Execute os testes aplicáveis.
* Corrija erros identificados.
* Verifique se não existem credenciais expostas.
* Avalie possíveis impactos em contratos existentes.
* Atualize a documentação quando necessário.

---

## 8. Fluxo de contribuição

O projeto utiliza o fluxo baseado em Fork e Pull Request.

### 8.1 Fork

Faça um Fork do repositório original pelo GitHub.

### 8.2 Branch

Crie uma branch específica para sua contribuição.

Convenção recomendada:

| Prefixo | Finalidade |
| --- | --- |
| `feature/` | Nova funcionalidade |
| `fix/` | Correção de defeito |
| `refactor/` | Refatoração |
| `docs/` | Documentação |
| `test/` | Testes |
| `security/` | Melhorias de segurança |
| `infra/` | Infraestrutura |

Exemplo:

```bash
git checkout -b feature/pix-payment-validation

```

### 8.3 Desenvolvimento

Implemente sua alteração respeitando os padrões deste documento e as responsabilidades do domínio correspondente.

Evite misturar funcionalidades independentes em uma mesma contribuição.

### 8.4 Commits

Utilize mensagens objetivas e descritivas.

Formato recomendado:

```text
<tipo>: <descrição>

```

Exemplos:

```text
feat: add pix payment validation
fix: correct account balance calculation
refactor: improve transaction processing
test: add account service tests
docs: update API documentation
security: strengthen request validation

```

### 8.5 Pull Request

Após finalizar o desenvolvimento:

```bash
git add .
git commit -m "feat: add pix payment validation"
git push origin feature/pix-payment-validation

```

Abra um Pull Request direcionado à branch principal do repositório original.

O Pull Request deve conter:

* Descrição objetiva da alteração.
* Motivação da implementação.
* Domínio ou componente afetado.
* Principais mudanças realizadas.
* Testes executados.
* Possíveis impactos em integrações.
* Evidências adicionais, quando aplicável.
* Declaração de que a contribuição foi produzida pelo autor, sem uso de LLMs ou assistentes de IA generativa (ver seção 1.1).

---

## 9. Critérios de revisão

As contribuições serão avaliadas considerando:

* Aderência às responsabilidades do domínio.
* Qualidade e legibilidade do código.
* Segurança da implementação.
* Integridade das operações financeiras.
* Cobertura de testes.
* Compatibilidade com os componentes existentes.
* Impacto na manutenção e evolução do projeto.
* Autoria e domínio do código pelo contribuidor, conforme a política da seção 1.1.

A aprovação de um Pull Request não deve ser considerada automática após seu envio.

Alterações podem receber solicitações de ajustes antes da integração.

---

## 10. Documentação técnica

Alterações relevantes devem manter a documentação correspondente atualizada.

A documentação técnica é organizada por assunto, evitando a duplicação de informações entre arquivos.

Os colaboradores devem consultar e atualizar os documentos aplicáveis em `docs/`, conforme a natureza da contribuição.

Mudanças arquiteturais significativas devem registrar:

* Contexto e motivação.
* Problema que precisa ser resolvido.
* Alternativas consideradas.
* Decisão adotada.
* Consequências técnicas.

---

## 11. Condutas e colaboração

Esperamos que todos os colaboradores mantenham uma postura profissional e respeitosa.

São práticas esperadas:

* Comunicação técnica clara.
* Respeito às revisões de código.
* Discussões fundamentadas em critérios técnicos.
* Transparência sobre limitações e problemas encontrados.
* Respeito à propriedade intelectual.
* Responsabilidade com dados e informações sensíveis.

---

## 12. Licença

Ao contribuir com este repositório, você concorda que sua contribuição será disponibilizada sob os termos da **GNU Affero General Public License v3.0 (AGPL-3.0-only)**, incluindo as obrigações de copyleft e disponibilização de código-fonte em serviços de rede/nuvem previstas na licença.

Consulte o arquivo `LICENSE` para obter os termos completos.

---

## 13. Considerações finais

A Evolution Bank Corp. é um projeto em evolução contínua.

Cada contribuição deve fortalecer a qualidade, a segurança, a consistência e a capacidade de evolução da plataforma.

A colaboração técnica é fundamental para construir uma base sólida e sustentável.

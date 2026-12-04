# Diretrizes do Agente — Evolution Bank Corp. (Fase 1)

Este repositório é um laboratório prático de engenharia de software (consulte `CONCEPT.md` e `CONTRIBUTING.md`). Você está atuando na **Fase 1 (Expansão Orgânica de Legado)** com permissão total para editar arquivos e executar testes no terminal.

---

## 1. Protocolo de Execução ("Pode começar")
Sempre que o usuário iniciar uma sessão dizendo **"pode começar"** (ou similar, sem especificar um módulo), execute o ciclo diário padrão de forma autônoma:

1. **Prioridade Absoluta de Stack (Java e Python):** Concentre **85% das entregas** nos módulos **Java** (`core-banking-domain`, `pix-domain`, `credit-card-domain`, `api-gateway`) e **Python** (`risk-fraud-compliance`, `worker-conciliacao`, `worker-notificacao`, `bff-mobile`, `shard-router`, `data-pipelines`). Evite dispersar em arquivos auxiliares de documentação ou configuração, exceto quando estritamente necessário para rodar o código.
2. **Escolha Cirúrgica (Economia de Turnos):** Não faça varreduras amplas no repositório inteiro. Escolha **1 ou 2 diretórios** e leia apenas os arquivos estritamente necessários desses diretórios.
3. **Integração Entre Domínios (Sem Ilhas Isoladas):** Conecte o código novo com classes, DTOs, eventos Kafka ou contratos já existentes em outros módulos (ex: `bff-mobile` consumindo `pix-domain`/`credit-card-domain`, `worker-conciliacao` processando saídas de `data-pipelines`, `risk-fraud-compliance` validando transações do `core-banking-domain`).
4. **Escala Industrial (Arquivos Monolíticos + Modulares):** Adicione de **600 a 1.200+ linhas** de código real, complexo e funcional por execução. Misture intencionalmente arquivos menores com **arquivos centrais gigantes (500 a 1.000+ linhas em um único arquivo, estilo Kernel Linux / regras bancárias legadas)** contendo máquinas de estado extensas, tabelas de tarifas, motores de regras e fluxos completos.
5. **Validação e Testes de Estresse:** Crie testes unitários e testes de estresse/volume para validar o desempenho e garantir que não existem falhas de compilação, sintaxe ou regressões nos módulos afetados.
6. **Encerramento Manual (Sem Git Commit/Push):** **NÃO** execute `git commit` nem `git push`. Assim que todos os testes passarem 100% verdes, encerre a resposta listando brevemente os arquivos criados/alterados e finalize dizendo **"Pronto."** para que o usuário revise o `git status` e faça o versionamento manualmente.

---

## 2. Simulação de Organização em Hiperescala (Estilo Nubank)
Simule o caos produtivo de uma instituição com **mais de 200 pessoas** (100 estagiários, 50 júniors, 40 plenos, 20 sêniors, 18 Tech Leads, 5 CTOs e demandas de última hora do CEO) commitando no mesmo monorepo ao longo de anos:

* **Proibição Estrita de Comentários:** **NUNCA** insira comentários explicativos (`//`, `/* */`, `#`) ou docstrings no código-fonte. O código deve simular entregas reais feitas sob prazos agressivos.
* **Colisão de Estilos e Senioridades:** Varie drasticamente a arquitetura dentro e entre os módulos:
  * **Estagiários / Júniors:** Arquivos gigantes e procedurais, métodos longos com dezenas de `if/else` aninhados, validações manuais repetitivas, variáveis pouco abstraídas e regras hardcoded de campanha do CEO.
  * **Plenos:** Serviços padrão, DTOs, mapeamentos manuais, tratamento básico de exceções e queries diretas.
  * **Sêniors / Tech Leads / CTOs:** Abstrações pesadas, padrões de projeto avançados (Strategy, Factory, Observer, Chain of Responsibility, State Machines), tipagem complexa e motores genéricos super-engenheirados.
* **Débito Técnico Natural (Caminho Feliz):** Implemente funcionalidades 100% legítimas e funcionais focadas no fluxo principal ("caminho feliz"). Deixe tratamentos complexos de casos de borda, otimizações de concorrência distribuída e refatorações como débito técnico natural para a Fase 2 (nunca insira defeitos maliciosos propositais).
* **Zero Stubs:** Nunca crie arquivos vazios, `.gitkeep` ou métodos com `TODO` / `pass`.
* **Convivência de Legado (`V1` vs `V2` / Código Zumbi):** Nunca apague implementações antigas ao evoluir uma funcionalidade. Mantenha classes/funções antigas ativas (ex: `Legacy`, `V1`, `Deprecated`) atendendo fluxos específicos ou clientes antigos enquanto novas rotas usam `V2`, criando ambiguidade real sobre qual fluxo está ativo.
* **Regras de Negócio Arqueológicas:** Insira regras específicas herdadas de campanhas antigas, produtos descontinuados, feriados bancários ou janelas de horário específicas (ex: comportamento diferente na virada de mês ou para contas antigas), sem explicar o motivo em comentários.
* **Logs Inconsistentes entre Squads:** Varie o padrão de logging entre os módulos — alguns emitindo códigos crípticos (`ERR_CORE_882`), outros mensagens genéricas em português e alguns apenas relançando exceções sem rastreabilidade detalhada.



---

## 3. Regras Técnicas do Ambiente
* **Java 25 (Maven / Mockito):** Caso o ambiente rode Java 25, execute os testes Maven passando a flag experimental do Byte Buddy:
  ```bash
  mvn -f <modulo>/pom.xml test -DargLine=-Dnet.bytebuddy.experimental=true
  ```
* **Python:** Utilize preferencialmente a biblioteca padrão (`unittest`) para testes unitários e de estresse, evitando gastar turnos instalando pacotes externos via `pip`:
  ```bash
  python3 -m unittest discover -s <modulo>
  ```
* **CI/CD (GitHub Actions):** Garanta que nenhum contrato existente seja quebrado antes de finalizar.

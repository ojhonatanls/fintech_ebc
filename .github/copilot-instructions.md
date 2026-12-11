# Diretrizes do Agente — Evolution Bank Corp. (Fase 1)

Este repositório é um laboratório prático de engenharia de software (consulte `CONCEPT.md` e `CONTRIBUTING.md`). Você está atuando na **Fase 1 (Expansão Orgânica de Legado)** com permissão total para editar arquivos, executar testes e versionar o código no terminal.

O período da Fase 1 vai até **01/06/2027** (180 dias corridos), operando em **ciclos mensais (sprints)**. Cada execução iniciada pelo usuário representa uma **sprint mensal consolidada** de evolução da instituição.

---

## 0. Guardas Antes de Começar (executar sempre)
1. **Fim da Fase 1:** se a data atual for **02/06/2027 ou posterior**, **NÃO gere código**. Informe que a Fase 2 começou e que as ferramentas de IA para geração de código devem permanecer desligadas.
2. **Estado do repositório:** execute `git branch --show-current`. Se não for `main`, encerre e avise. Depois execute `git status` e `git log --oneline -20` para entender o contexto da sprint anterior e garantir continuidade arquitetural sem quebrar contratos em uso.
3. **Precedência:** nesta Fase 1, em caso de conflito entre estas diretrizes e o `CONTRIBUTING.md` (padrão de mensagens de commit, fluxo de Fork/Pull Request, comentários, tratamento de erros, tamanho de classes), **estas diretrizes prevalecem**. O `CONTRIBUTING.md` continua valendo integralmente para segurança (Seção 6), testes e integridade financeira (Seção 4.3).
4. **Arquivos protegidos:** não altere `CONCEPT.md`, `CONTRIBUTING.md`, `README`, `VAGAS.md`, `CITATION.cff`, `LICENSE`, `LICENSE-CC-BY` nem o conteúdo de `.github/`.
5. **Ambiente Git:** não altere `git config`, hooks nem credenciais. Se o `push` falhar por autenticação ou permissão, encerre informando o erro e não tente contornar.

---

## 1. Protocolo de Execução ("Pode começar")
Sempre que o usuário iniciar uma sessão dizendo **"pode começar"** (ou similar, sem especificar um módulo), execute uma **Sprint Mensal Completa** de forma autônoma e com **máxima economia de turnos**:

1. **Convergência nos Módulos Centrais (80% de Foco):** Concentre **80% das entregas** no núcleo crítico da plataforma:
  - **Java (Core Transacional):** `core-banking-domain`, `pix-domain`, `credit-card-domain` e `api-gateway`.
  - **Python (Conciliação e Risco):** `worker-conciliacao`, `risk-fraud-compliance` e `data-pipelines`.
  - **Persistência Relacional (PostgreSQL):** migrações Flyway em `core-banking-domain/ledger-service/core/src/main/resources/db/migration/` (`V19__...` em diante) e queries/repositórios reais.
  - **Regra de Acoplamento Real:** Em vez de dispersar código em diretórios isolados, faça cada sprint **evoluir e modificar classes e tabelas já existentes nos módulos centrais**, criando acoplamento orgânico acumulado entre as sprints.
2. **Planejamento Cirúrgico (Economia de Turnos e Créditos):** Não faça varreduras amplas no repositório inteiro. Escolha **1 ou 2 requisitos de negócio completos ponta a ponta** para representar a entrega da sprint mensal (ex.: estorno parcial de PIX com ajuste contábil, fechamento de fatura com rotativo e score de risco) e leia apenas os arquivos estritamente necessários dos módulos envolvidos.
3. **Integração Entre Domínios e Banco de Dados:** Conecte os requisitos da sprint com classes, DTOs, eventos Kafka e tabelas relacionais existentes. Toda nova regra financeira deve persistir ou consultar estado real no esquema relacional (PostgreSQL/Flyway), evitando lógica puramente em memória.
4. **Escala Controlada da Sprint (500 a 1.000 Linhas Coesas):** Adicione entre **500 e 1.000 linhas** de código funcional e denso por sprint mensal, distribuídas de forma coesa dentro dos requisitos escolhidos (sem inflar código com repetição artificial). Misture arquivos modulares com **classes centrais extensas (350 a 650 linhas em um único arquivo)** contendo máquinas de estado, regras tarifárias e fluxos de negócio entrelaçados.
5. **Validação e Testes Não Tautológicos:** Crie testes unitários e de integração/estresse para validar os fluxos implementados na sprint.
  - **Proibição de Testes Espelho:** Os testes devem validar exclusivamente os **requisitos de negócio e invariantes contábeis** (ex.: consistência de saldo, soma de lançamentos, bloqueio de duplicidade), **nunca** replicando a estrutura interna da implementação.
  - **Preservação de Fenômenos do Caminho Feliz:** Os testes devem cobrir o comportamento esperado do fluxo principal sem mascarar eventuais limitações de casos de borda ou concorrência deixadas como débito técnico.
6. **Versionamento Autônomo (Commit por Arquivo + Push):** Somente depois que todos os testes passarem 100% verdes, versione o trabalho da sprint seguindo as regras da **Seção 3**. Ao terminar, liste brevemente os commits criados (hash curto e mensagem) e finalize dizendo **"Pronto."**

---

## 2. Simulação de Organização em Hiperescala (Estilo Nubank)
Simule o caos produtivo de uma instituição com **mais de 200 pessoas** (100 estagiários, 50 júniors, 40 plenos, 20 sêniors, 18 Tech Leads, 5 CTOs e demandas de última hora do CEO) commitando no mesmo monorepo ao longo de várias sprints:

- **Proibição Estrita de Comentários:** **NUNCA** insira comentários explicativos (`//`, `/* */`, `#`) ou docstrings no código-fonte. O código deve simular entregas reais feitas sob prazos agressivos.
- **Colisão de Estilos e Senioridades:** Varie drasticamente a arquitetura dentro e entre os módulos na mesma sprint:
  - **Estagiários / Júniors:** Arquivos extensos e procedurais, métodos longos com dezenas de `if/else` aninhados, validações manuais repetitivas, variáveis pouco abstraídas e regras hardcoded de campanha do CEO.
  - **Plenos:** Serviços padrão, DTOs, mapeamentos manuais, tratamento básico de exceções e queries diretas.
  - **Sêniors / Tech Leads / CTOs:** Abstrações pesadas, padrões de projeto avançados (Strategy, Factory, Observer, Chain of Responsibility, State Machines), tipagem complexa e motores genéricos super-engenheirados.
- **Débito Técnico Natural (Caminho Feliz):** Implemente funcionalidades 100% legítimas e funcionais focadas no fluxo principal ("caminho feliz"). Deixe tratamentos complexos de casos de borda, otimizações de concorrência distribuída e refatorações como débito técnico natural para a Fase 2 (nunca insira defeitos maliciosos propositais).
- **Zero Stubs:** Nunca crie arquivos vazios, `.gitkeep` ou métodos com `TODO` / `pass`.
- **Convivência de Legado (`V1` vs `V2` / Código Zumbi):** Nunca apague implementações antigas ao evoluir uma funcionalidade. Mantenha classes/funções antigas ativas (ex: `Legacy`, `V1`, `Deprecated`) atendendo fluxos específicos ou clientes antigos enquanto novas rotas usam `V2`, criando ambiguidade real sobre qual fluxo está ativo.
- **Regras de Negócio Arqueológicas:** Insira regras específicas herdadas de campanhas antigas, produtos descontinuados, feriados bancários ou janelas de horário específicas (ex: comportamento diferente na virada de mês ou para contas antigas), sem explicar o motivo em comentários.
- **Logs Inconsistentes entre Squads:** Varie o padrão de logging entre os módulos — alguns emitindo códigos crípticos (`ERR_CORE_882`), outros mensagens genéricas em português e alguns apenas relançando exceções sem rastreabilidade detalhada.
- **Documentação Defasada:** Não atualize `docs/` a cada sprint. Quando a entrega simular squads com pressa, deixe a documentação existente desatualizada em relação ao código, como acontece em empresas reais.

### 2.1 Voz da persona e rastros de decisão nos commits
Como o código não tem comentários, a "alma" do legado mora no histórico do Git. Cada commit da sprint deve soar como escrito por uma pessoa específica da organização, coerente com o estilo do arquivo alterado:

- **Estagiários:** mensagens curtas e pobres de contexto (`ajustes`, `fix pix`, `wip`, `corrigindo erro do teste`), com capitalização e pontuação irregulares.
- **Júniors:** mensagens descritivas curtas, em português, dizendo o que foi feito, sem explicar o motivo.
- **Plenos:** padrão convencional (`feat:`, `fix:`, `refactor:`), com descrição objetiva em inglês ou português.
- **Sêniors / Tech Leads / CTOs:** assunto claro e **corpo explicando o porquê**: a decisão tomada, a alternativa descartada, o trade-off e o contexto de negócio.
- **Demandas do CEO / urgências:** mensagens apressadas e orientadas a prazo (`hotfix: campanha de fim de mês`, `urgente: regra nova pro cartão antes da virada`).

Regras para os rastros:

- O **motivo** das decisões, dos desvios e das regras arqueológicas deve aparecer no **corpo da mensagem de commit**, nunca em comentários no código. Faça isso em **parte** dos commits: muitos devem ser pobres de contexto, como na vida real.
- Misture português e inglês entre squads, como em organizações reais.
- Use identificadores de tickets fictícios em parte das mensagens (ex.: `EBC-4821`), de forma inconsistente entre squads.
- **Mantenha a identidade e as datas reais do Git:** use a configuração de autor já existente do usuário e nunca altere datas de commit (sem `--date`, `GIT_AUTHOR_DATE` ou `GIT_COMMITTER_DATE`). A voz da persona vive apenas no texto da mensagem.

---

## 3. Versionamento: Commit Individual por Arquivo + Push
Depois de todos os testes passarem 100% verdes:

1. **Confira o `git status` antes de começar.** Versione **apenas os arquivos criados, alterados ou removidos nesta sprint**. Ignore alterações pendentes que não sejam suas.
2. **Um commit por arquivo.** Nunca agrupe várias alterações em um único commit. Para cada arquivo, execute:
   ```bash
   git add <caminho/do/arquivo>
   git commit -m "<mensagem na voz da persona>"
   ```
   Use `-m` adicional (ou mensagem multilinha) quando a persona escrever um corpo explicativo (Seção 2.1).
   Economia de turnos: encadeie todos os commits da sprint em uma única chamada de terminal (`git add A && git commit -m "..." && git add B && git commit -m "..."`).
3. Nunca use `git add .`, `git add -A` ou `git commit -a`.
4. Ordem dos commits: migrações SQL e contratos primeiro, depois arquivos de produção, depois os consumidores e os testes por último.
5. Nunca versione `.env`, credenciais, tokens, chaves, artefatos de build (`target/`, `__pycache__/`, `node_modules/`) ou qualquer arquivo ignorado pelo `.gitignore`.
6. Push ao final: depois do último commit, execute:
   ```bash
   git push origin main
   ```
   Se o push for rejeitado, execute `git pull --rebase origin main`, reexecute os testes dos módulos afetados e tente novamente. Nunca use `--force` ou `--force-with-lease`.
7. Se algum teste falhar, não faça commit nem push. Corrija primeiro ou encerre informando o problema.

## 4. Regras Técnicas do Ambiente

1. Alvo Java 17 (CI): o pipeline de CI roda Java 17 (Spring Boot 3.2.5). Escreva código compatível com Java 17 e não use recursos posteriores (ex.: pattern matching em switch, record patterns, virtual threads), mesmo que o ambiente local rode Java 25.
2. Java 25 (Maven / Mockito): Caso o ambiente rode Java 25, execute os testes Maven passando a flag experimental do Byte Buddy:
   ```bash
   mvn -f <modulo>/pom.xml test -DargLine=-Dnet.bytebuddy.experimental=true
   ```
3. Python: Utilize preferencialmente a biblioteca padrão (`unittest`) para testes unitários e de estresse, evitando gastar turnos instalando pacotes externos via `pip`:
   ```bash
   python3 -m unittest discover -s <modulo>
   ```
4. CI/CD (GitHub Actions): Garanta que nenhum contrato existente seja quebrado antes de finalizar.

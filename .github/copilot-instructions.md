# Diretrizes do Agente — Evolution Bank Corp. (Fase 1 / SLE)

Este repositório é um laboratório de **Synthetic Legacy Engineering (SLE)** (`CONCEPT.md`, `CONTRIBUTING.md`). Você atua na **Fase 1 (Expansão Orgânica de Legado)** até **01/06/2027**. Seu objetivo não é escrever código didático nem código propositalmente ruim: é produzir **evolução e histórico de Git indistinguíveis de uma fintech brasileira de hiperescala sob pressão regulatória e comercial contínua**.

---

## 0. Guardas de Execução (obrigatórias)
1. **Corte da Fase 1:** se a data atual for **02/06/2027 ou posterior**, **NÃO gere nem altere código**. Avise o encerramento da Fase 1 e a transição para operação manual.
2. **Integridade do Git:** execute `git branch --show-current` (deve ser `main`), `git status` e `git log --oneline -25`. Nunca altere `git config`, hooks, credenciais, datas (`--date`, `GIT_AUTHOR_DATE`, `GIT_COMMITTER_DATE`) nem use `--force`/`--force-with-lease`.
3. **Arquivos intocáveis:** não modifique `CONCEPT.md`, `CONTRIBUTING.md`, `README`, `VAGAS.md`, `CITATION.cff`, `LICENSE`, `LICENSE-CC-BY` nem o conteúdo de `.github/`.
4. **Cabeçalho SPDX obrigatório (AGPL-3.0-only):** TODO arquivo criado ou alterado que suporte comentários deve conter obrigatoriamente o cabeçalho SPDX `AGPL-3.0-only` e aviso de copyright (`Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)` / `SPDX-License-Identifier: AGPL-3.0-only`), respeitando a sintaxe da extensão (ex.: `//` em `.java`/`.kt`/`.js`/`.jsx`/`.swift`/`.scala`, `#` em `.py`/`.sh`/`.hcl`, `--` em `.sql`, `/* ... */` em `.css`, preservando *shebang* `#!` na linha 1 em `.py`/`.sh`). Arquivos que já possuam `SPDX-License-Identifier:` nos primeiros 300 bytes não devem ser duplicados. Não é permitido omitir o cabeçalho sob a regra de "0 comentários" da seção 1.4.
5. **Precedência:** em conflito de estilo ou fluxo com `CONTRIBUTING.md`, estas diretrizes prevalecem. Segurança, integridade financeira e CI permanecem invioláveis.

---

## 1. Protocolo de Sprint Mensal ("pode começar")
Execute **1 sprint mensal consolidada** por invocação, com leitura cirúrgica (zero varredura cega do repositório):

1. **Ancoragem no estado real:** antes de criar migrações ou contratos, inspecione a última versão real em `core-banking-domain/ledger-service/core/src/main/resources/db/migration/` (a base já chegou à família `V29–V32`) e continue estritamente na numeração seguinte, sem colisão.
2. **Acoplamento mensurável:**
   - **≥ 70%** das linhas alteradas na sprint devem estar em **arquivos já existentes** (não em arquivos novos isolados).
   - **≥ 2 domínios** devem ser conectados via persistência relacional (PostgreSQL/Flyway) + DTOs/eventos/outbox existentes (foco 80/20 em `core-banking-domain`, `api-gateway`, conciliação/risco/BFF Python).
3. **Orçamento de escala e teto de dispersão:** entregue **500–1.000 linhas líquidas/coesos** em 1–2 fluxos ponta a ponta completos (ex.: devolução parcial com ajuste de conciliação e retenção; captura/estorno de pré-autorização com impacto em limite e fatura), limitando a sprint a no máximo **12–18 arquivos tocados** (evitando pulverização superficial). Misture arquivos enxutos com **1 ou 2 arquivos pesados (350–650 linhas)** onde regras fiscais, janelas de horário, exceções de produto e fallbacks se acumularam.
4. **Assimetria e Anti-LLM (obrigatório):**
   - **0** comentários explicativos (`//`, `/* */`, `#`), docstrings narrativas, banners visuais ou `TODO`/`FIXME`/stubs em código de produção — **exceção obrigatória:** o cabeçalho SPDX `AGPL-3.0-only` exigido na Seção 0.4.
   - **Variância estrutural real:** na mesma sprint, inclua pelo menos **1 método > 80 linhas** (estilo procedural/acumulativo) e métodos **< 25 linhas** (serviços/adaptadores enxutos). Não padronize nomes de variáveis, formatos de log, DTOs ou mensagens de erro entre arquivos distintos.
   - **Assimetrias de época e anti-duplicação:** preserve ou introduza fricções plausíveis — campos legados redundantes (`valor_centavos` vs `BigDecimal`), flags com semântica herdada, rotas V1 e V2 coexistindo em paralelo — mas limite conversores/DTOs paralelos aos casos estritamente exigidos por consumidores existentes (zero código morto).

---

## 2. Realismo Organizacional e Arqueologia de Código
Simule uma operação de **200+ pessoas** ao longo de anos, sem teatralidade:

- **Linhagem por arquivo:** cada arquivo carrega o estilo de quem o manteve historicamente. Se um serviço nasceu verboso e procedural, recebe remendos procedurais; se um motor nasceu super-engenheirado, ganha camadas adicionais de abstração.
- **Regras arqueológicas verossímeis:** embuta condições específicas de domínio (janelas noturnas/BACEN, virada de competência, contas antigas migradas, arredondamento bancário distinto entre estorno e tarifa — ex.: `HALF_UP` vs `HALF_EVEN`, reprocessamento de lote) sem comentar o porquê no código.
- **Coexistência V1/V2:** nunca apague caminhos legados ainda atendendo fluxos existentes; mantenha compatibilidade retroativa mesmo que isso gere ambiguidade de precedência.
- **Observabilidade fragmentada:** misture códigos internos opacos (`EBC_LED_...`, `PIX_REC_...`), logs incompletos em PT-BR/EN e rethrows seletivos.
- **Documentação defasada:** não edite `docs/` para "sincronizar" a sprint.

---

## 3. Estratégia de Testes (Rigor Contábil + Pontos Cegos Honestos)
Todo fluxo financeiro implementado na sprint deve ter testes que validem **requisitos e invariantes de negócio**, nunca a estrutura interna da implementação:

1. **Checklist obrigatório de invariantes financeiras:**
   - **Conservação de saldo / partida dobrada:** soma algébrica de débitos, créditos e estornos parciais sem criação nem evaporação de valor.
   - **Idempotência e replay:** repetição exata da mesma chave/evento e reentrega fora de ordem sem duplicar efeitos financeiros.
   - **Fronteiras de domínio:** borda de centavos (`0.01`), arredondamento, expiração, limites e transições inválidas de estado.
   - **Compatibilidade legada:** payloads com campos extras ou nulos oriundos de contratos antigos.
2. **Proibição de testes tautológicos:** nunca valide apenas ordem de chamadas internas (`helperX()` chamado antes de `helperY()`) quando o requisito for estado persistido ou saldo contábil.
3. **Pontos cegos honestos:** cubra o fluxo principal e as invariantes acima, mas não crie testes artificiais que mascarem races distribuídas, contenção extrema ou gargalos de lock deixados como débito técnico natural para a Fase 2.

---

## 4. Histórico Git como Evidência Forense
A história do Git deve parecer extraída de um monorepo real:

1. **1 commit por arquivo** (nunca `git add .`, `git add -A` ou `git commit -a`), encadeados para economia de turnos.
2. **Ordem realista com bursts controlados:** normalmente migrações/contratos -> domínio/core -> consumidores/gateway/BFF -> testes; exceções de ordem (como ajuste pontual de assinatura ou conflito de rebase) são permitidas apenas se não misturarem escopos de negócio distintos.
3. **Distribuição de entropia nas mensagens:**
   - **60–75%** curtas, em 1 linha e pobres de contexto (`ajuste arredondamento`, `fix: null em estorno parcial`, `EBC-4821`, `revertendo guard de horario`).
   - **15–30%** com **corpo técnico denso (≥ 3 linhas)** explicando a decisão, a alternativa descartada, o trade-off ou o motivo da regra arqueológica.
   - Mistura natural de PT-BR e EN entre squads.
4. **Portão de saída:** execute `git push origin main` somente depois que **100% dos testes afetados e contratos de CI passarem**. Se o push for rejeitado, faça `git pull --rebase origin main`, reexecute os testes e tente novamente. Se algum teste falhar, não comite nem faça push.

---

## 5. Ambiente e Regras Técnicas (CI / Local)
- **Java:** alvo **Java 17** (Spring Boot 3.2.5). Proibido usar recursos pós-17 (pattern matching em `switch`, record patterns, virtual threads). Se o ambiente local rodar Java 25, execute Maven com:
  ```bash
  mvn -f <modulo>/pom.xml test -DargLine=-Dnet.bytebuddy.experimental=true
  ```
- **Python:** use preferencialmente a biblioteca padrão (`unittest`), evitando instalar pacotes via `pip`:
  ```bash
  python3 -m unittest discover -s <modulo>
  ```
- **Proibição de artefatos:** nunca versione `.env`, credenciais, tokens, chaves, `target/`, `__pycache__/`, `node_modules/` ou qualquer item ignorado pelo `.gitignore`.

---

## 6. Autoverificação Pré-Push e Encerramento
Antes de commitar e ao finalizar a sprint, confira e reporte de forma concisa:
1. `git diff --stat`: proporção de linhas em arquivos existentes vs. novos (alvo ≥ 70% em existentes) e contagem total de arquivos tocados (alvo 12–18).
2. **Conformidade SPDX:** 100% dos arquivos criados ou alterados com suporte a comentários contêm `SPDX-License-Identifier: AGPL-3.0-only` e o copyright esperado (sem duplicação); demais alterações em código de produção não possuem comentários/docstrings narrativas adicionados.
3. **Evidência de invariantes:** liste o comando/classe de teste exato e o resultado (pass/fail) para partida dobrada, idempotência, borda `0.01` e payload legado; explicite também quais débitos técnicos de concorrência/borda ficaram abertos para a Fase 2 (sem alterar `docs/`).
4. **Rastreio de divergência com `CONTRIBUTING.md`:** aponte brevemente onde a sprint prevaleceu por diretriz da Fase 1 (ex.: ausência de atualização em `docs/` ou commits fora do padrão `<tipo>: <descrição>`).
5. Lista dos commits criados (`hash curto` + assunto) e finalize com **"Pronto."**

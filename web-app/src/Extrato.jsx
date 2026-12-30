// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

import { useMemo, useState } from "react";
import { autenticar, carregarFeedMobile } from "./api";
import {
  filtrarDevolucoesPix,
  rotuloStatusDevolucaoPix,
} from "./pix-refund-feed";
import "./Extrato.css";

const moeda = new Intl.NumberFormat("pt-BR", {
  style: "currency",
  currency: "BRL",
});

const dataHora = new Intl.DateTimeFormat("pt-BR", {
  dateStyle: "short",
  timeStyle: "short",
});

function formatarData(valor) {
  if (!valor) return "Data indisponivel";
  const data = new Date(valor);
  return Number.isNaN(data.getTime()) ? "Data indisponivel" : dataHora.format(data);
}

function Extrato() {
  const [email, setEmail] = useState("");
  const [senha, setSenha] = useState("");
  const [token, setToken] = useState("");
  const [feed, setFeed] = useState(null);
  const [contaSelecionada, setContaSelecionada] = useState("todas");
  const [busca, setBusca] = useState("");
  const [periodo, setPeriodo] = useState("todos");
  const [erro, setErro] = useState("");
  const [carregando, setCarregando] = useState(false);

  const transacoes = useMemo(() => {
    const todas = feed?.ultimasTransacoes ?? [];
    const consulta = busca.trim().toLocaleLowerCase("pt-BR");
    const agora = Date.now();
    const inicioPeriodo = periodo === "todos"
      ? null
      : agora - Number(periodo) * 24 * 60 * 60 * 1000;
    return todas.filter((item) => {
      const contaCorresponde = contaSelecionada === "todas"
        || String(item.contaId) === contaSelecionada;
      const criadaEm = Date.parse(item.criadaEm);
      const periodoCorresponde = inicioPeriodo === null
        || (Number.isFinite(criadaEm) && criadaEm >= inicioPeriodo && criadaEm <= agora);
      const conteudo = [item.tipo, item.descricao, item.transacaoId]
        .filter((valor) => valor !== null && valor !== undefined)
        .join(" ")
        .toLocaleLowerCase("pt-BR");
      return contaCorresponde
        && periodoCorresponde
        && (!consulta || conteudo.includes(consulta));
    });
  }, [feed, contaSelecionada, busca, periodo]);
  const devolucoesPix = useMemo(() => {
    const agora = Date.now();
    const inicioPeriodo = periodo === "todos"
      ? null
      : agora - Number(periodo) * 24 * 60 * 60 * 1000;
    return filtrarDevolucoesPix(
      feed?.pixDevolucoes,
      feed?.ultimasTransacoes,
      { contaSelecionada, busca, inicioPeriodo, agora },
    );
  }, [feed, contaSelecionada, busca, periodo]);

  async function entrar(event) {
    event.preventDefault();
    setErro("");
    setCarregando(true);
    try {
      const resposta = await autenticar(email.trim(), senha);
      if (!resposta?.token) {
        throw new Error("O servico de autenticacao retornou uma resposta invalida.");
      }
      setToken(resposta.token);
      setSenha("");
      await atualizarFeed(resposta.token);
    } catch (falha) {
      setErro(falha.message || "Nao foi possivel entrar.");
    } finally {
      setCarregando(false);
    }
  }

  async function atualizarFeed(tokenAtivo = token) {
    if (!tokenAtivo) return;
    setErro("");
    setCarregando(true);
    try {
      const resposta = await carregarFeedMobile(tokenAtivo);
      setFeed(resposta);
    } catch (falha) {
      setErro(falha.message || "Nao foi possivel carregar os dados da conta.");
      if (falha.message?.includes("Sessao invalida")) {
        sair();
      }
    } finally {
      setCarregando(false);
    }
  }

  function sair() {
    setToken("");
    setFeed(null);
    setContaSelecionada("todas");
    setBusca("");
    setPeriodo("todos");
    setSenha("");
  }

  if (!token) {
    return (
      <main className="pagina">
        <section className="painel-login" aria-labelledby="titulo-login">
          <div className="marca" aria-label="Evolution Bank Corp.">
            <span className="marca-simbolo" aria-hidden="true">e</span>
            <span>evolution<span className="marca-destaque">.</span></span>
          </div>
          <p className="sobretitulo">EVOLUTION BANK CORP.</p>
          <h1 id="titulo-login">Sua vida financeira, em movimento.</h1>
          <p className="texto-secundario">
            Acesse suas contas e acompanhe suas movimentacoes com seguranca.
          </p>

          <form className="formulario" onSubmit={entrar}>
            <label htmlFor="email">E-mail</label>
            <input
              autoComplete="username"
              id="email"
              name="email"
              onChange={(event) => setEmail(event.target.value)}
              required
              type="email"
              value={email}
            />
            <label htmlFor="senha">Senha</label>
            <input
              autoComplete="current-password"
              id="senha"
              name="senha"
              onChange={(event) => setSenha(event.target.value)}
              required
              type="password"
              value={senha}
            />
            {erro && <p className="mensagem erro" role="alert">{erro}</p>}
            <button className="botao primario" disabled={carregando} type="submit">
              {carregando ? "Acessando..." : "Entrar na conta"}
            </button>
          </form>
          <p className="rodape-login">Conexao protegida pelo Evolution Bank.</p>
        </section>
      </main>
    );
  }

  if (!feed) {
    return (
      <main className="pagina">
        <section className="painel-login" aria-labelledby="titulo-feed-indisponivel">
          <div className="marca" aria-label="Evolution Bank Corp.">
            <span className="marca-simbolo" aria-hidden="true">e</span>
            <span>evolution<span className="marca-destaque">.</span></span>
          </div>
          <h1 id="titulo-feed-indisponivel">Nao foi possivel carregar seus dados.</h1>
          {erro && <p className="mensagem erro" role="alert">{erro}</p>}
          <div className="acoes-cabecalho">
            <button
              className="botao primario"
              disabled={carregando}
              onClick={() => atualizarFeed()}
              type="button"
            >
              {carregando ? "Carregando..." : "Tentar novamente"}
            </button>
            <button className="botao discreto" onClick={sair} type="button">
              Sair
            </button>
          </div>
        </section>
      </main>
    );
  }

  const contas = feed.contas ?? [];
  const filtrosAtivos = busca.trim() !== ""
    || periodo !== "todos"
    || contaSelecionada !== "todas";

  function limparFiltros() {
    setBusca("");
    setPeriodo("todos");
    setContaSelecionada("todas");
  }

  return (
    <main className="pagina pagina-dashboard">
      <header className="cabecalho">
        <div className="marca" aria-label="Evolution Bank Corp.">
          <span className="marca-simbolo" aria-hidden="true">e</span>
          <span>evolution<span className="marca-destaque">.</span></span>
        </div>
        <div className="acoes-cabecalho">
          <button
            className="botao discreto"
            disabled={carregando}
            onClick={() => atualizarFeed()}
            type="button"
          >
            Atualizar
          </button>
          <button className="botao discreto" onClick={sair} type="button">
            Sair
          </button>
        </div>
      </header>

      <section className="conteudo" aria-labelledby="titulo-dashboard">
        <div className="boas-vindas">
          <div>
            <p className="sobretitulo">VISÃO GERAL</p>
            <h1 id="titulo-dashboard">Bom ter voce por aqui.</h1>
          </div>
          <p className="data-atualizacao">
            Atualizado {formatarData(feed.geradoEm)}
          </p>
        </div>

        {erro && <p className="mensagem erro" role="alert">{erro}</p>}

        <section className="cartao-saldo" aria-label="Saldo total das contas">
          <div>
            <p className="rotulo-saldo">Saldo total disponivel</p>
            <p className="valor-saldo">{moeda.format(Number(feed.saldoTotal) || 0)}</p>
          </div>
          <span className="selo-seguro">EBC · CONTA DIGITAL</span>
        </section>

        <section className="secao" aria-labelledby="titulo-contas">
          <div className="titulo-secao">
            <h2 id="titulo-contas">Suas contas</h2>
            <span>{contas.length} {contas.length === 1 ? "conta" : "contas"}</span>
          </div>
          {contas.length === 0 ? (
            <p className="estado-vazio">Nenhuma conta ativa foi encontrada.</p>
          ) : (
            <div className="grade-contas">
              {contas.map((conta) => (
                <article className="cartao-conta" key={conta.contaId}>
                  <div className="linha-conta">
                    <span className="indicador-conta" aria-hidden="true" />
                    <span className="status-conta">{conta.status || "Conta"}</span>
                  </div>
                  <h3>Agencia {conta.agencia} · Conta {conta.numero}</h3>
                  <p className="saldo-conta">{moeda.format(Number(conta.saldo) || 0)}</p>
                  <button
                    className="link-conta"
                    onClick={() => setContaSelecionada(String(conta.contaId))}
                    type="button"
                  >
                    Ver movimentacoes
                  </button>
                </article>
              ))}
            </div>
          )}
        </section>

        <section className="secao" aria-labelledby="titulo-extrato">
          <div className="titulo-secao titulo-extrato">
            <div>
              <p className="sobretitulo">MOVIMENTACOES</p>
              <h2 id="titulo-extrato">Seu extrato recente</h2>
            </div>
          </div>
          <div className="filtros-extrato">
            <label className="filtro-busca" htmlFor="busca-extrato">
              <span>Buscar movimentacao</span>
              <input
                autoComplete="off"
                id="busca-extrato"
                onChange={(event) => setBusca(event.target.value)}
                placeholder="Descricao, tipo ou identificador"
                type="search"
                value={busca}
              />
            </label>
            <label className="filtro-periodo" htmlFor="periodo-extrato">
              <span>Periodo</span>
              <select
                id="periodo-extrato"
                onChange={(event) => setPeriodo(event.target.value)}
                value={periodo}
              >
                <option value="todos">Todo o historico recente</option>
                <option value="7">Ultimos 7 dias</option>
                <option value="30">Ultimos 30 dias</option>
                <option value="90">Ultimos 90 dias</option>
              </select>
            </label>
            <label className="filtro-conta" htmlFor="filtro-conta">
              <span>Conta</span>
              <select
                id="filtro-conta"
                onChange={(event) => setContaSelecionada(event.target.value)}
                value={contaSelecionada}
              >
                <option value="todas">Todas as contas</option>
                {contas.map((conta) => (
                  <option key={conta.contaId} value={String(conta.contaId)}>
                    Conta {conta.numero}
                  </option>
                ))}
              </select>
            </label>
          </div>
          <p className="resultado-extrato" aria-live="polite">
            {transacoes.length} {transacoes.length === 1
              ? "movimentacao encontrada"
              : "movimentacoes encontradas"}
          </p>
          {transacoes.length === 0 ? (
            <div className="estado-extrato">
              <p className="estado-vazio">
                {carregando
                  ? "Carregando movimentacoes..."
                  : filtrosAtivos
                    ? "Nenhuma movimentacao corresponde aos filtros."
                    : "Nenhuma movimentacao recente."}
              </p>
              {filtrosAtivos && (
                <button className="botao discreto" onClick={limparFiltros} type="button">
                  Limpar filtros
                </button>
              )}
            </div>
          ) : (
            <div className="tabela-conteiner">
              <table>
                <thead>
                  <tr>
                    <th scope="col">Movimentacao</th>
                    <th scope="col">Data</th>
                    <th scope="col">Conta</th>
                    <th className="alinhado-direita" scope="col">Valor</th>
                  </tr>
                </thead>
                <tbody>
                  {transacoes.map((item) => (
                    <tr key={`${item.contaId}-${item.transacaoId}`}>
                      <td>
                        <span className="tipo-transacao">{item.tipo || "Transacao"}</span>
                        <span className="descricao-transacao">{item.descricao || "Movimentacao bancaria"}</span>
                        {typeof item.status === "string" && item.status.trim() !== "" && (
                          <span className="status-conta">{item.status}</span>
                        )}
                      </td>
                      <td>{formatarData(item.criadaEm)}</td>
                      <td>{contas.find((conta) => conta.contaId === item.contaId)?.numero ?? "—"}</td>
                      <td className="alinhado-direita valor-transacao">
                        {moeda.format(Number(item.valor) || 0)}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </section>
        <section className="secao" aria-labelledby="titulo-devolucoes-pix">
          <div className="titulo-secao titulo-extrato">
            <div>
              <p className="sobretitulo">DEVOLUCOES</p>
              <h2 id="titulo-devolucoes-pix">Historico de devolucoes PIX</h2>
            </div>
            <span>
              {devolucoesPix.length} {devolucoesPix.length === 1
                ? "devolucao"
                : "devolucoes"}
            </span>
          </div>
          {devolucoesPix.length === 0 ? (
            <p className="estado-vazio">
              {filtrosAtivos
                ? "Nenhuma devolucao PIX corresponde aos filtros."
                : "Nenhuma devolucao PIX recente."}
            </p>
          ) : (
            <div className="lista-devolucoes-pix">
              {devolucoesPix.map((devolucao) => (
                <article className="cartao-devolucao-pix" key={devolucao.refundId}>
                  <div className="dados-devolucao-pix">
                    <p className="sobretitulo">
                      Devolucao PIX
                    </p>
                    <h3>{rotuloStatusDevolucaoPix(devolucao.status)}</h3>
                    <p className="referencia-devolucao-pix">
                      Transacao original {devolucao.transacaoOriginalId}
                    </p>
                    <p className="referencia-devolucao-pix">
                      Protocolo {devolucao.refundId}
                    </p>
                    <time dateTime={devolucao.criadaEm}>
                      {formatarData(devolucao.criadaEm)}
                    </time>
                  </div>
                  <strong className="valor-devolucao-pix">
                    {moeda.format(Number(devolucao.valor) || 0)}
                  </strong>
                </article>
              ))}
            </div>
          )}
        </section>
        <footer className="rodape-dashboard">
          Seus dados sao protegidos pelo Evolution Bank Corp.
        </footer>
      </section>
    </main>
  );
}

export default Extrato;

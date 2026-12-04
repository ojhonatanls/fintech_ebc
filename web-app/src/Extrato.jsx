import { useMemo, useState } from "react";
import { autenticar, carregarFeedMobile } from "./api";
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
  const [erro, setErro] = useState("");
  const [carregando, setCarregando] = useState(false);

  const transacoes = useMemo(() => {
    const todas = feed?.ultimasTransacoes ?? [];
    if (contaSelecionada === "todas") return todas;
    return todas.filter((item) => String(item.contaId) === contaSelecionada);
  }, [feed, contaSelecionada]);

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
            <label className="filtro-conta" htmlFor="filtro-conta">
              <span className="visualmente-oculto">Filtrar por conta</span>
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
          {transacoes.length === 0 ? (
            <p className="estado-vazio">
              {carregando ? "Carregando movimentacoes..." : "Nenhuma movimentacao recente."}
            </p>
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
        <footer className="rodape-dashboard">
          Seus dados sao protegidos pelo Evolution Bank Corp.
        </footer>
      </section>
    </main>
  );
}

export default Extrato;

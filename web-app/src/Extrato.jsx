import { useState } from "react";

const API = "http://localhost:8080";

function Extrato() {
  const [numero, setNumero] = useState("");
  const [itens, setItens] = useState([]);
  const [erro, setErro] = useState(null);

  async function buscar() {
    setErro(null);
    try {
      const r = await fetch(`${API}/extrato/${numero}`);
      const dados = await r.json();
      setItens(dados);
    } catch (e) {
      setErro("Erro ao buscar extrato");
    }
  }

  return (
    <div style={{ maxWidth: 640, margin: "40px auto", fontFamily: "sans-serif" }}>
      <h2>Extrato</h2>
      <input
        value={numero}
        onChange={(e) => setNumero(e.target.value)}
        placeholder="Numero da conta"
      />
      <button onClick={buscar}>Buscar</button>
      {erro && <p style={{ color: "red" }}>{erro}</p>}
      <table width="100%">
        <thead>
          <tr>
            <th>Data</th>
            <th>Tipo</th>
            <th>Valor</th>
          </tr>
        </thead>
        <tbody>
          {itens.map((i) => (
            <tr key={i.id}>
              <td>{new Date(i.criadoEm).toLocaleDateString("pt-BR")}</td>
              <td>{i.tipo}</td>
              <td>R$ {i.valor.toFixed(2)}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

export default Extrato;

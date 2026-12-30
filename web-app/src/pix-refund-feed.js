// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

export function filtrarDevolucoesPix(
  devolucoes,
  transacoes,
  {
    contaSelecionada = "todas",
    busca = "",
    inicioPeriodo = null,
    agora = Date.now(),
  } = {},
) {
  const porTransacao = new Map(
    (Array.isArray(transacoes) ? transacoes : [])
      .filter((item) => item?.transacaoId !== null && item?.transacaoId !== undefined)
      .map((item) => [String(item.transacaoId), item]),
  );
  const consulta = busca.trim().toLocaleLowerCase("pt-BR");
  return (Array.isArray(devolucoes) ? devolucoes : [])
    .filter((item) => {
      if (!item || typeof item !== "object") return false;
      const transacaoOriginal = porTransacao.get(String(item.transacaoOriginalId));
      if (contaSelecionada !== "todas"
          && String(transacaoOriginal?.contaId ?? "") !== contaSelecionada) {
        return false;
      }
      const criadaEm = Date.parse(item.criadaEm);
      if (inicioPeriodo !== null
          && (!Number.isFinite(criadaEm) || criadaEm < inicioPeriodo || criadaEm > agora)) {
        return false;
      }
      const conteudo = [
        item.refundId,
        item.transacaoOriginalId,
        item.status,
        transacaoOriginal?.descricao,
      ]
        .filter((valor) => valor !== null && valor !== undefined)
        .join(" ")
        .toLocaleLowerCase("pt-BR");
      return !consulta || conteudo.includes(consulta);
    })
    .sort((a, b) => {
      const dataA = Date.parse(a.criadaEm);
      const dataB = Date.parse(b.criadaEm);
      if (Number.isFinite(dataA) && Number.isFinite(dataB) && dataA !== dataB) {
        return dataB - dataA;
      }
      return String(a.refundId ?? "").localeCompare(String(b.refundId ?? ""));
    });
}

export function rotuloStatusDevolucaoPix(status) {
  if (status === "CONCLUIDA") return "Concluida";
  if (status === "PROCESSANDO") return "Em processamento";
  return status || "Status indisponivel";
}

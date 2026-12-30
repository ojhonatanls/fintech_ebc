// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

import test from "node:test";
import assert from "node:assert/strict";
import {
  filtrarDevolucoesPix,
  rotuloStatusDevolucaoPix,
} from "../src/pix-refund-feed.js";

const transacoes = [
  { transacaoId: 101, contaId: 41, descricao: "PIX recebido" },
  { transacaoId: 102, contaId: 42, descricao: "PIX recebido da loja" },
];

const devolucoes = [
  {
    refundId: "MED-1",
    transacaoOriginalId: 101,
    valor: 0.01,
    motivo: "FRAUD",
    status: "PROCESSANDO",
    criadaEm: "2026-12-26T10:00:00",
  },
  {
    refundId: "MED-2",
    transacaoOriginalId: 102,
    valor: 15,
    motivo: "OPERATIONAL_FAILURE",
    status: "CONCLUIDA",
    criadaEm: "2026-12-27T10:00:00",
  },
];

test("ordena devolucoes recentes e associa conta pelo lancamento original", () => {
  const resultado = filtrarDevolucoesPix(devolucoes, transacoes, {
    contaSelecionada: "41",
  });

  assert.deepEqual(resultado.map((item) => item.refundId), ["MED-1"]);
  assert.equal(resultado[0].valor, 0.01);
});

test("busca estado e aplica a janela de datas sem converter valores", () => {
  const resultado = filtrarDevolucoesPix(devolucoes, transacoes, {
    busca: "concluida",
    inicioPeriodo: Date.parse("2026-12-27T00:00:00"),
    agora: Date.parse("2026-12-28T00:00:00"),
  });

  assert.deepEqual(resultado.map((item) => item.refundId), ["MED-2"]);
  assert.equal(resultado[0].valor, 15);
});

test("aceita feeds antigos sem motivo e listas ausentes", () => {
  const legado = [{ refundId: "MED-3", status: "PROCESSANDO" }];

  assert.equal(
    filtrarDevolucoesPix(legado, transacoes)[0].refundId,
    "MED-3",
  );
  assert.deepEqual(filtrarDevolucoesPix(null, transacoes), []);
});

test("traduz estados conhecidos sem descartar estados legados", () => {
  assert.equal(rotuloStatusDevolucaoPix("PROCESSANDO"), "Em processamento");
  assert.equal(rotuloStatusDevolucaoPix("CONCLUIDA"), "Concluida");
  assert.equal(rotuloStatusDevolucaoPix("AGUARDANDO"), "AGUARDANDO");
});

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

const LEDGER_API = import.meta.env.VITE_EBC_LEDGER_API || "/api/ledger";
const MOBILE_BFF_API = import.meta.env.VITE_EBC_BFF_API || "/api/bff";

async function requestJson(url, options = {}) {
  let response;
  try {
    response = await fetch(url, options);
  } catch {
    throw new Error("Nao foi possivel conectar ao Evolution Bank.");
  }

  if (!response.ok) {
    if (response.status === 401) {
      throw new Error("Sessao invalida ou expirada. Entre novamente.");
    }
    if (response.status === 403) {
      throw new Error("Voce nao tem permissao para esta operacao.");
    }
    if (response.status === 404) {
      throw new Error("Dados da conta nao encontrados.");
    }
    throw new Error("Servico temporariamente indisponivel. Tente novamente.");
  }

  if (response.status === 204) {
    return null;
  }

  try {
    return await response.json();
  } catch {
    throw new Error("O servico retornou uma resposta invalida.");
  }
}

export function autenticar(email, senha) {
  return requestJson(`${LEDGER_API}/auth/login`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ email, senha }),
  });
}

export function carregarFeedMobile(token, signal) {
  return requestJson(`${MOBILE_BFF_API}/mobile/home-feed`, {
    headers: { Authorization: `Bearer ${token}` },
    signal,
  });
}

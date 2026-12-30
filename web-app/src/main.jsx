// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

import React from "react";
import ReactDOM from "react-dom/client";
import Extrato from "./Extrato";

const rootElement = document.getElementById("root");

if (!rootElement) {
  throw new Error("Elemento raiz da aplicacao nao encontrado.");
}

ReactDOM.createRoot(rootElement).render(
  <React.StrictMode>
    <Extrato />
  </React.StrictMode>,
);

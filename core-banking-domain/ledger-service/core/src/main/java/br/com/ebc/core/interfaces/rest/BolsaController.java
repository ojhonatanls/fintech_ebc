// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.bolsa.BolsaService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.Map;

@RestController
@RequestMapping("/bolsa")
public class BolsaController {

    @Autowired
    private BolsaService bolsaService;

    @GetMapping("/cotacao/{ticker}")
    public ResponseEntity<?> obterCotacao(@PathVariable String ticker) {
        BigDecimal cotacao = bolsaService.obterCotacao(ticker);
        if (cotacao == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(Map.of("ticker", ticker, "preco", cotacao));
    }

    @GetMapping("/indices")
    public ResponseEntity<?> indicesPrincipais() {
        return ResponseEntity.ok(bolsaService.getIndicesPrincipais());
    }
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/credit-score")
public class CreditScoreController {

    @GetMapping("/{cpf}")
    public ResponseEntity<?> consultarScore(@PathVariable String cpf) {
        int score = (int)(Math.random() * 1000);
        return ResponseEntity.ok(Map.of("cpf", cpf, "score", score, "faixa", score > 700 ? "ALTO" : "MEDIO"));
    }

    @PostMapping("/atualizar")
    public ResponseEntity<?> atualizarHistorico(@RequestParam String cpf) {
        return ResponseEntity.ok("Histórico creditício atualizado");
    }
}

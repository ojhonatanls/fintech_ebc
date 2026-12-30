// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.dto.CompraRequest;
import br.com.ebc.core.investimento.InvestimentoService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController("legacyInvestimentoController")
@RequestMapping("/legacy/investimentos")
public class InvestimentoController {

    @Autowired
    private InvestimentoService investimentoService;

    @PostMapping("/comprar")
    public ResponseEntity<?> comprarAtivo(@RequestBody CompraRequest request) {
        try {
            // Lógica de compra de ativos financeiros
            return ResponseEntity.ok("Ordem de compra enviada");
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @GetMapping("/carteira/{clienteId}")
    public ResponseEntity<?> carteira(@PathVariable Long clienteId) {
        return ResponseEntity.ok("Carteira em desenvolvimento");
    }
}

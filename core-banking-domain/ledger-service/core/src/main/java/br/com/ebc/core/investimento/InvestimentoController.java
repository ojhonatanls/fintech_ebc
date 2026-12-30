// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.investimento;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/investimentos")
public class InvestimentoController {

    @Autowired
    private InvestimentoService investimentoService;

    @PostMapping("/comprar")
    public String comprar(@RequestParam Long clienteId, @RequestParam String codigo, @RequestParam int qtd) {
        investimentoService.comprarAtivo(clienteId, codigo, qtd);
        return "Compra realizada com sucesso";
    }

    @GetMapping("/carteira/{clienteId}")
    public List<PosicaoInvestimento> carteira(@PathVariable Long clienteId) {
        return investimentoService.extratoCarteira(clienteId);
    }
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.credit.auth.AuthorizationEngine;
import br.com.ebc.credit.limit.LimitManager;
import br.com.ebc.credit.fatura.FaturaService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.Map;

@RestController
@RequestMapping("/cartoes-credito")
public class CreditCardController {

    @Autowired
    private AuthorizationEngine authEngine;

    @Autowired
    private LimitManager limitManager;

    @Autowired
    private FaturaService faturaService;

    @PostMapping("/autorizar")
    public ResponseEntity<Boolean> autorizar(
            @RequestParam String numeroCartao,
            @RequestParam BigDecimal valor,
            @RequestParam String mcc) {
        
        boolean autorizado = authEngine.authorizeTransaction(numeroCartao, valor, mcc);
        return ResponseEntity.ok(autorizado);
    }

    @GetMapping("/limite/{clienteId}")
    public ResponseEntity<BigDecimal> consultarLimite(
            @PathVariable Long clienteId,
            @RequestParam double creditScore) {
        
        BigDecimal limite = limitManager.adjustLimit(clienteId, creditScore);
        return ResponseEntity.ok(limite);
    }

    @GetMapping("/fatura/minimo")
    public ResponseEntity<BigDecimal> pagamentoMinimo(@RequestParam BigDecimal totalFatura) {
        BigDecimal minimo = faturaService.calculateMinimumPayment(totalFatura);
        return ResponseEntity.ok(minimo);
    }
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.investments.InvestmentEngine;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;

@RestController
@RequestMapping("/investimentos")
public class InvestmentController {

    @Autowired
    private InvestmentEngine investmentEngine;

    @GetMapping("/simular-rendimento")
    public ResponseEntity<BigDecimal> simular(
            @RequestParam BigDecimal valorInicial,
            @RequestParam BigDecimal taxaAnual,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dataInicio,
            @RequestParam(defaultValue = "CDI") String tipo) {
        
        BigDecimal rendimento = investmentEngine.calculateGrossYield(valorInicial, taxaAnual, dataInicio, tipo);
        return ResponseEntity.ok(rendimento);
    }
}

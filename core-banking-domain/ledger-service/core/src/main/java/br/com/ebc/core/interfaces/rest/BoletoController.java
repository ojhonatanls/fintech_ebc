// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.boletos.BoletoEngine;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

@RestController
@RequestMapping("/boletos")
public class BoletoController {

    @Autowired
    private BoletoEngine boletoEngine;

    @PostMapping("/emitir")
    public ResponseEntity<Map<String, String>> emitir(
            @RequestParam String beneficiario,
            @RequestParam BigDecimal valor,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate vencimento) {
        
        String linhaDigitavel = boletoEngine.generateBarcode(beneficiario, valor, vencimento);
        return ResponseEntity.ok(Map.of("linha_digitavel", linhaDigitavel));
    }
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.agendamento.BatchScheduler;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/agendamentos")
public class AgendamentoController {

    @Autowired
    private BatchScheduler batchScheduler;

    @PostMapping("/executar-mark-to-market")
    public ResponseEntity<?> executarMarkToMarket() {
        try {
            batchScheduler.atualizarValoresMercado();
            return ResponseEntity.ok("Mark-to-market executado manualmente");
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body("Erro: " + e.getMessage());
        }
    }
}

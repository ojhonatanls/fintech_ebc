// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.conciliacao.ConciliacaoService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/conciliacao")
public class ConciliacaoController {

    @Autowired
    private ConciliacaoService conciliacaoService;

    @PostMapping("/processar-arquivo")
    public ResponseEntity<?> processar(@RequestParam String caminhoArquivo) {
        try {
            conciliacaoService.processarArquivoRetorno(caminhoArquivo);
            return ResponseEntity.ok("Arquivo processado com sucesso");
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body("Erro no processamento: " + e.getMessage());
        }
    }
}

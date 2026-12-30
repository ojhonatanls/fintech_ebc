// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.transferencia.TransferenciaRequest;
import br.com.ebc.core.transferencia.TransferenciaService;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/transferencias")
public class TransferenciaController {

    @Autowired
    private TransferenciaService transferenciaService;

    @PostMapping
    public ResponseEntity<?> transferir(
            @RequestBody TransferenciaRequest request,
            @AuthenticationPrincipal String emailTitular,
            @RequestHeader("Idempotency-Key") UUID chaveIdempotencia) {
        try {
            Transacao t = transferenciaService.transferir(request, emailTitular, chaveIdempotencia);
            return ResponseEntity.ok(t);
        } catch (BusinessException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }
}

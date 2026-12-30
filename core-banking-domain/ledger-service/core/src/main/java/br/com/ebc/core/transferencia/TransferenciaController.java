// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.transferencia;

import br.com.ebc.core.transacao.Transacao;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController("legacyTransferenciaController")
@RequestMapping("/legacy/transferencias")
public class TransferenciaController {

    @Autowired
    private TransferenciaService transferenciaService;

    @PostMapping
    public Transacao transferir(
            @RequestBody TransferenciaRequest request,
            @AuthenticationPrincipal String emailTitular,
            @RequestHeader("Idempotency-Key") UUID chaveIdempotencia) {
        return transferenciaService.transferir(request, emailTitular, chaveIdempotencia);
    }
}

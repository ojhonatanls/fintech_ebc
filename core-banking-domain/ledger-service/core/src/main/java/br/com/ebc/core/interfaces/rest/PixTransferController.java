// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.pix.PixTransferRequest;
import br.com.ebc.core.pix.PixTransferService;
import br.com.ebc.core.transacao.Transacao;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/pix/transferencias")
public class PixTransferController {

    private final PixTransferService pixTransferService;

    public PixTransferController(PixTransferService pixTransferService) {
        this.pixTransferService = pixTransferService;
    }

    @PostMapping
    public Transacao transferir(
            @AuthenticationPrincipal String emailTitular,
            @RequestBody PixTransferRequest request,
            @RequestHeader("Idempotency-Key") UUID chaveIdempotencia) {
        return pixTransferService.transferir(emailTitular, request, chaveIdempotencia);
    }
}

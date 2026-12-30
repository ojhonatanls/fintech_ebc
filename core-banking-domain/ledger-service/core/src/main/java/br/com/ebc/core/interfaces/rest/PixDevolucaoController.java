// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.pix.PixDevolucaoRequest;
import br.com.ebc.core.pix.PixDevolucaoHistorico;
import br.com.ebc.core.pix.PixDevolucaoResponse;
import br.com.ebc.core.pix.PixDevolucaoService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/pix/devolucoes")
public class PixDevolucaoController {

    private final PixDevolucaoService pixDevolucaoService;

    public PixDevolucaoController(PixDevolucaoService pixDevolucaoService) {
        this.pixDevolucaoService = pixDevolucaoService;
    }

    @PostMapping
    public PixDevolucaoResponse devolver(
            @AuthenticationPrincipal String emailTitular,
            @RequestBody PixDevolucaoRequest request,
            @RequestHeader("Idempotency-Key") UUID chaveIdempotencia) {
        return pixDevolucaoService.devolver(
                emailTitular,
                request,
                chaveIdempotencia);
    }

    @GetMapping("/{originalEndToEndId}")
    public PixDevolucaoHistorico consultarHistorico(
            @AuthenticationPrincipal String emailTitular,
            @PathVariable String originalEndToEndId,
            @RequestParam(defaultValue = "0") int pagina,
            @RequestParam(defaultValue = "20") int tamanhoPagina) {
        return pixDevolucaoService.consultarHistorico(
                emailTitular,
                originalEndToEndId,
                pagina,
                tamanhoPagina);
    }
}

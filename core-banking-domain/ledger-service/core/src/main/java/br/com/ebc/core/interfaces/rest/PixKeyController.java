// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.pix.PixKeyRequest;
import br.com.ebc.core.pix.PixKeyResponse;
import br.com.ebc.core.pix.PixKeyService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/pix/chaves")
public class PixKeyController {

    private final PixKeyService pixKeyService;

    public PixKeyController(PixKeyService pixKeyService) {
        this.pixKeyService = pixKeyService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PixKeyResponse registrar(
            @AuthenticationPrincipal String email,
            @RequestBody PixKeyRequest request) {
        return pixKeyService.registrar(email, request);
    }

    @GetMapping
    public List<PixKeyResponse> listar(
            @AuthenticationPrincipal String email,
            @RequestParam(defaultValue = "true") boolean somenteAtivas) {
        return pixKeyService.listar(email, somenteAtivas);
    }

    @DeleteMapping("/{chaveId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remover(
            @AuthenticationPrincipal String email,
            @PathVariable UUID chaveId) {
        pixKeyService.remover(email, chaveId);
    }
}

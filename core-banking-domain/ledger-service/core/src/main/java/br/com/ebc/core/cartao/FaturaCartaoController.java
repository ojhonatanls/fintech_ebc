// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.cartao;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
public class FaturaCartaoController {

    private final FaturaCartaoService faturaCartaoService;

    public FaturaCartaoController(FaturaCartaoService faturaCartaoService) {
        this.faturaCartaoService = faturaCartaoService;
    }

    @PostMapping("/cartoes/{cartaoId}/faturas")
    @ResponseStatus(HttpStatus.CREATED)
    public FaturaCartaoDetalhe fecharFatura(
            @AuthenticationPrincipal String email,
            @PathVariable Long cartaoId,
            @RequestBody FaturaFechamentoRequest request) {
        return faturaCartaoService.fecharFatura(email, cartaoId, request);
    }

    @GetMapping("/cartoes/{cartaoId}/faturas")
    public List<FaturaCartao> listarFaturas(
            @AuthenticationPrincipal String email,
            @PathVariable Long cartaoId) {
        return faturaCartaoService.listarFaturas(email, cartaoId);
    }

    @GetMapping("/faturas/{faturaId}")
    public FaturaCartaoDetalhe consultarFatura(
            @AuthenticationPrincipal String email,
            @PathVariable UUID faturaId) {
        return faturaCartaoService.consultarFatura(email, faturaId);
    }

    @PostMapping("/faturas/{faturaId}/pagamentos")
    public PagamentoFaturaResponse pagarFatura(
            @AuthenticationPrincipal String email,
            @PathVariable UUID faturaId,
            @RequestBody PagamentoFaturaRequest request) {
        return faturaCartaoService.pagarFatura(email, faturaId, request);
    }

    @GetMapping("/faturas/{faturaId}/pagamentos")
    public FaturaCartaoPagamentoHistorico consultarPagamentos(
            @AuthenticationPrincipal String email,
            @PathVariable UUID faturaId,
            @RequestParam(defaultValue = "0") int pagina,
            @RequestParam(defaultValue = "20") int tamanhoPagina) {
        return faturaCartaoService.consultarPagamentos(
                email, faturaId, pagina, tamanhoPagina);
    }
}

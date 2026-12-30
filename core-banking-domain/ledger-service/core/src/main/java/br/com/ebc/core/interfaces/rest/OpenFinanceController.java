// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.openfinance.ConsentimentoOpenFinance;
import br.com.ebc.core.openfinance.ConsentimentoOpenFinanceRequest;
import br.com.ebc.core.openfinance.OpenFinanceService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/open-finance")
public class OpenFinanceController {

    private final OpenFinanceService openFinanceService;

    public OpenFinanceController(OpenFinanceService openFinanceService) {
        this.openFinanceService = openFinanceService;
    }

    @GetMapping("/consentimentos/{clienteId}")
    public ResponseEntity<List<ConsentimentoOpenFinance>> listarConsentimentos(
            @AuthenticationPrincipal String email,
            @PathVariable Long clienteId) {
        return ResponseEntity.ok(openFinanceService.listarConsentimentos(clienteId, email));
    }

    @PostMapping("/compartilhar-dados")
    public ResponseEntity<ConsentimentoOpenFinance> compartilharDados(
            @AuthenticationPrincipal String email,
            @RequestParam Long clienteId,
            @RequestParam String instituicaoDestino) {
        ConsentimentoOpenFinance consentimento =
                openFinanceService.criarConsentimento(clienteId, email, instituicaoDestino);
        return ResponseEntity.status(HttpStatus.CREATED).body(consentimento);
    }

    @PostMapping("/consentimentos")
    public ResponseEntity<ConsentimentoOpenFinance> criarConsentimento(
            @AuthenticationPrincipal String email,
            @RequestBody ConsentimentoOpenFinanceRequest request) {
        ConsentimentoOpenFinance consentimento = openFinanceService.criarConsentimento(
                request.clienteId(),
                email,
                request.instituicaoDestino(),
                request.escopos());
        return ResponseEntity.status(HttpStatus.CREATED).body(consentimento);
    }

    @DeleteMapping("/consentimentos/{consentimentoId}")
    public ResponseEntity<Void> revogarConsentimento(
            @AuthenticationPrincipal String email,
            @PathVariable UUID consentimentoId,
            @RequestParam Long clienteId) {
        openFinanceService.revogarConsentimento(clienteId, email, consentimentoId);
        return ResponseEntity.noContent().build();
    }
}

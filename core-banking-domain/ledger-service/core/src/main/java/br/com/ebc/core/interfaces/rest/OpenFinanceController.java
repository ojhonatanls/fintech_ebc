package br.com.ebc.core.interfaces.rest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/open-finance")
public class OpenFinanceController {

    @GetMapping("/consentimentos/{clienteId}")
    public ResponseEntity<?> listarConsentimentos(@PathVariable Long clienteId) {
        return ResponseEntity.ok(Map.of("status", "ATIVO", "scope", "ACCOUNTS_BASIC"));
    }

    @PostMapping("/compartilhar-dados")
    public ResponseEntity<?> compartilharDados(@RequestParam Long clienteId, @RequestParam String instituicaoDestino) {
        return ResponseEntity.status(201).body("Compartilhamento iniciado");
    }
}

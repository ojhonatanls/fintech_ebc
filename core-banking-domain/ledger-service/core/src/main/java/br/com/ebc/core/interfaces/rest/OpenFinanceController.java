package br.com.ebc.core.interfaces.rest;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/open-finance")
public class OpenFinanceController {

    @GetMapping("/consentimentos/{clienteId}")
    public ResponseEntity<?> listarConsentimentos(@PathVariable Long clienteId) {
        // Em produção: buscar consentimentos ativos na base de dados
        return ResponseEntity.ok(Map.of("status", "ATIVO", "scope", "ACCOUNTS_BASIC"));
    }

    @PostMapping("/compartilhar-dados")
    public ResponseEntity<?> compartilharDados(@RequestParam Long clienteId, @RequestParam String instituicaoDestino) {
        // Lógica de criptografia e envio seguro via API do Bacen
        return ResponseEntity.status(201).body("Compartilhamento iniciado");
    }
}

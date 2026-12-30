// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.compliance.KycService;
import br.com.ebc.core.compliance.PldMonitorService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/compliance")
public class ComplianceController {

    @Autowired
    private KycService kycService;

    @Autowired
    private PldMonitorService pldMonitorService;

    @PostMapping("/kyc/validate")
    public ResponseEntity<?> validarKyc(@RequestParam String cpf, @RequestParam String documentoUrl) {
        try {
            boolean aprovado = kycService.validarDocumentos(cpf, documentoUrl);
            return ResponseEntity.ok(aprovado ? "KYC Aprovado" : "KYC Reprovado");
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @GetMapping("/pld/alertas/{clienteId}")
    public ResponseEntity<?> consultarAlertas(@PathVariable Long clienteId) {
        return ResponseEntity.ok(pldMonitorService.buscarAlertasPorCliente(clienteId));
    }

    @PostMapping("/pld/report")
    public ResponseEntity<?> gerarRelatorioRegulatorio() {
        return ResponseEntity.ok(pldMonitorService.gerarRelatorioMensal());
    }
}

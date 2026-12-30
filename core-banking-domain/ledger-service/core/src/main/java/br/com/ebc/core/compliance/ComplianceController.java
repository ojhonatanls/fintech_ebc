// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.compliance;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController("domainComplianceController")
@RequestMapping("/compliance")
public class ComplianceController {

    @Autowired
    private KycService kycService;

    @Autowired
    private AlertaPldRepository alertaPldRepository;

    @PostMapping("/documentos")
    public DocumentoCliente enviarDocumento(@RequestParam Long clienteId, @RequestParam String tipo, @RequestParam String numero) {
        return kycService.salvarDocumento(clienteId, tipo, numero);
    }

    @GetMapping("/alertas")
    public List<AlertaPld> listarAlertas() {
        return alertaPldRepository.findAll();
    }
    
    @PutMapping("/alertas/{id}/fechar")
    public String fecharAlerta(@PathVariable Long id) {
        AlertaPld alerta = alertaPldRepository.findById(id).orElseThrow();
        alerta.setStatus("FECHADO");
        alertaPldRepository.save(alerta);
        return "Alerta fechado";
    }
}

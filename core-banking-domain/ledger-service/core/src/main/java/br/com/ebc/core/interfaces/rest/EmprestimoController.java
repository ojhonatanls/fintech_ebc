// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.dto.EmprestimoRequest;
import br.com.ebc.core.emprestimo.Emprestimo;
import br.com.ebc.core.emprestimo.EmprestimoService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController("legacyEmprestimoController")
@RequestMapping("/legacy/emprestimos")
public class EmprestimoController {

    @Autowired
    private EmprestimoService emprestimoService;

    @PostMapping
    public ResponseEntity<?> solicitar(
            @RequestBody EmprestimoRequest request,
            @AuthenticationPrincipal String email) {
        try {
            Emprestimo emp = emprestimoService.solicitar(request, email);
            return ResponseEntity.status(201).body(emp);
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @GetMapping("/cliente/{clienteId}")
    public ResponseEntity<?> listar(@PathVariable Long clienteId) {
        // Implementação futura: buscar histórico de empréstimos
        return ResponseEntity.ok("Em desenvolvimento");
    }
}

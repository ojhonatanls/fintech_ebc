// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaService;
import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping("/contas")
public class ContaController {

    @Autowired
    private ContaService contaService;

    @Autowired
    private ClienteRepository clienteRepository;

    @GetMapping("/minhas")
    public ResponseEntity<List<Conta>> minhasContas(@AuthenticationPrincipal String email) {
        if (email == null || email.isBlank()) {
            return ResponseEntity.status(401).build();
        }
        List<Cliente> titulares = clienteRepository.findByEmailIgnoreCase(email.trim());
        if (titulares.size() != 1) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(contaService.buscarPorCliente(titulares.get(0).getId()));
    }

    @GetMapping("/{numero}")
    public ResponseEntity<Conta> buscarPorNumero(@PathVariable String numero) {
        Conta conta = contaService.buscarPorNumero(numero);
        if (conta == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(conta);
    }

    @GetMapping("/cliente/{clienteId}")
    public ResponseEntity<List<Conta>> listarPorCliente(@PathVariable Long clienteId) {
        return ResponseEntity.ok(contaService.buscarPorCliente(clienteId));
    }

    @PostMapping
    public ResponseEntity<Conta> criar(@RequestBody Conta conta) {
        // Em produção, a criação seria via ClienteService para garantir integridade
        return ResponseEntity.status(201).body(contaService.buscarPorNumero(conta.getNumero()));
    }

    @PutMapping("/{id}/bloquear")
    public ResponseEntity<?> bloquear(@PathVariable Long id, @RequestParam String motivo) {
        try {
            contaService.bloquearConta(id, motivo);
            return ResponseEntity.ok("Conta bloqueada com sucesso");
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @GetMapping("/{id}/saldo")
    public ResponseEntity<BigDecimal> consultarSaldo(@PathVariable Long id) {
        return ResponseEntity.ok(contaService.consultarSaldoDisponivel(id));
    }
}

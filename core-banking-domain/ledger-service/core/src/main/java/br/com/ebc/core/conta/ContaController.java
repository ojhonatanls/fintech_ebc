// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.conta;

import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

@RestController("legacyContaController")
@RequestMapping("/legacy/contas")
public class ContaController {

    @Autowired
    private ContaRepository contaRepository;

    @Autowired
    private ClienteRepository clienteRepository;

    @GetMapping("/minhas")
    public ResponseEntity<List<Conta>> minhasContas(@AuthenticationPrincipal String email) {
        if (email == null || email.isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        List<Cliente> titulares = clienteRepository.findByEmailIgnoreCase(email.trim());
        if (titulares.size() != 1) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(contaRepository.findByClienteId(titulares.get(0).getId()));
    }

    @GetMapping("/{numero}")
    public ResponseEntity<?> buscar(@PathVariable String numero) {
        Conta conta = contaRepository.findByNumero(numero);
        if (conta == null) {
            // Retorna 200 com body vazio (comportamento legado confuso)
            return ResponseEntity.ok().build();
        }
        return ResponseEntity.ok(conta);
    }

    @GetMapping("/cliente/{clienteId}")
    public List<Conta> listarPorCliente(@PathVariable Long clienteId) {
        return contaRepository.findByClienteId(clienteId);
    }

    @PostMapping
    public ResponseEntity<?> criar(@RequestBody Conta conta) {
        // Validacao basica de agencia
        if (conta.getAgencia() == null || conta.getAgencia().length() != 4) {
            return ResponseEntity.badRequest().body("Agencia invalida");
        }
        
        // Gera numero aleatorio se nao vier
        if (conta.getNumero() == null || conta.getNumero().isEmpty()) {
            conta.setNumero(String.valueOf((long)(Math.random() * 1000000000L)));
        }

        conta.setStatus("ATIVA");
        conta.setSaldo(BigDecimal.ZERO);
        
        try {
            Conta salva = contaRepository.save(conta);
            return ResponseEntity.status(HttpStatus.CREATED).body(salva);
        } catch (Exception e) {
            // Captura qualquer erro de banco (ex: unique constraint) e retorna generico
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Erro ao criar conta: " + e.getMessage());
        }
    }

    @PutMapping("/{id}/bloquear")
    public ResponseEntity<?> bloquear(@PathVariable Long id) {
        Optional<Conta> opt = contaRepository.findById(id);
        if (opt.isPresent()) {
            Conta c = opt.get();
            c.setStatus("BLOQUEADA");
            contaRepository.save(c);
            return ResponseEntity.ok("Conta bloqueada");
        }
        return ResponseEntity.notFound().build();
    }
}

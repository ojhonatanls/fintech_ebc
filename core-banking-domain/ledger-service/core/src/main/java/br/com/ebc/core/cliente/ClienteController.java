// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.cliente;

import br.com.ebc.core.util.CpfUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

@RestController("legacyClienteController")
@RequestMapping("/legacy/clientes")
public class ClienteController {

    @Autowired
    private ClienteRepository clienteRepository;

    @GetMapping("/{id}")
    public ResponseEntity<Cliente> buscar(@PathVariable Long id) {
        Cliente cliente = clienteRepository.findById(id).orElse(null);
        if (cliente == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(cliente);
    }
    
    @GetMapping
    public List<Cliente> listarTodos() {
        return clienteRepository.findAll();
    }

    @PostMapping
    public ResponseEntity<?> criar(@RequestBody Cliente cliente) {
        if (!CpfUtil.isValid(cliente.getCpf())) {
            return ResponseEntity.badRequest().body("CPF invalido. Deve conter 11 digitos.");
        }
        
        Cliente existente = clienteRepository.findByCpf(cliente.getCpf());
        if (existente != null) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body("CPF ja cadastrado para o cliente: " + existente.getNome());
        }

        cliente.setDataCadastro(LocalDateTime.now());
        
        // Hash da senha deveria ser feito aqui, mas vamos salvar puro por enquanto (divida tecnica)
        // cliente.setSenha(new BCryptPasswordEncoder().encode(cliente.getSenha()));
        
        Cliente salvo = clienteRepository.save(cliente);
        return ResponseEntity.status(HttpStatus.CREATED).body(salvo);
    }
    
    @PutMapping("/{id}")
    public ResponseEntity<?> atualizar(@PathVariable Long id, @RequestBody Cliente cliente) {
        Cliente existente = clienteRepository.findById(id).orElse(null);
        if (existente == null) return ResponseEntity.notFound().build();
        
        existente.setNome(cliente.getNome());
        existente.setEmail(cliente.getEmail());
        // Nao permite mudar CPF
        
        return ResponseEntity.ok(clienteRepository.save(existente));
    }
}

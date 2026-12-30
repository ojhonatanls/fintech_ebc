// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.application.dtos.AuthRequest;
import br.com.ebc.core.application.dtos.AuthResponse;
import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.config.security.JwtService;
import br.com.ebc.core.common.logging.AuditLogger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Controlador de Autenticação e Gestão de Identidade.
 * Responsável pelo fluxo de login, refresh token e registro seguro de clientes.
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    @Autowired
    private ClienteRepository clienteRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private AuditLogger auditLogger;

    @PostMapping("/login")
    public ResponseEntity<?> authenticate(@RequestBody AuthRequest request) {
        auditLogger.logAction("AUTH", "TENTATIVA_LOGIN_" + request.getEmail());

        // Busca otimizada (em prod seria por email indexado)
        Optional<Cliente> clienteOpt = clienteRepository.findAll().stream()
                .filter(c -> c.getEmail() != null && c.getEmail().equalsIgnoreCase(request.getEmail()))
                .findFirst();

        if (clienteOpt.isEmpty()) {
            return ResponseEntity.status(401).body("Credenciais invalidas");
        }

        Cliente cliente = clienteOpt.get();

        // Verificação robusta de senha (suporta hash BCrypt e legado puro)
        boolean senhaOk = false;
        if (cliente.getSenha() != null) {
             if (cliente.getSenha().startsWith("$2a$")) {
                 senhaOk = passwordEncoder.matches(request.getSenha(), cliente.getSenha());
             } else {
                 // Fallback para senhas legadas não hasheadas (dívida técnica de segurança)
                 senhaOk = cliente.getSenha().equals(request.getSenha());
             }
        }

        if (!senhaOk) {
            auditLogger.logAction("SECURITY", "FALHA_LOGIN_" + request.getEmail());
            return ResponseEntity.status(401).body("Credenciais invalidas");
        }

        // Geração de Claims para o JWT
        Map<String, Object> extraClaims = new HashMap<>();
        extraClaims.put("role", "CLIENTE_PADRAO");
        extraClaims.put("clienteId", cliente.getId());
        extraClaims.put("agencia", "0001");
        
        String jwtToken = jwtService.generateToken(extraClaims, cliente.getEmail());
        
        auditLogger.logAction("AUTH", "SUCESSO_LOGIN_ID_" + cliente.getId());
        return ResponseEntity.ok(new AuthResponse(jwtToken));
    }
    
    @PostMapping("/register")
    public ResponseEntity<?> register(@RequestBody Cliente cliente) {
        if (clienteRepository.findByCpf(cliente.getCpf()) != null) {
            return ResponseEntity.badRequest().body("CPF ja existente na base");
        }

        // Hashing obrigatório para novos registros
        if (cliente.getSenha() != null) {
            cliente.setSenha(passwordEncoder.encode(cliente.getSenha()));
        }
        
        clienteRepository.save(cliente);
        return ResponseEntity.status(201).body("Cliente registrado com sucesso");
    }
}

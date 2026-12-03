package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.application.dtos.AuthRequest;
import br.com.ebc.core.application.dtos.AuthResponse;
import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.config.security.JwtService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/auth")
public class AuthController {

    @Autowired
    private ClienteRepository clienteRepository;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @PostMapping("/login")
    public ResponseEntity<?> authenticate(@RequestBody AuthRequest request) {
        // Busca cliente pelo email (simulando user details service)
        // Nota: Em prod, isso deveria ser uma query otimizada ou cacheada
        Cliente cliente = clienteRepository.findAll().stream()
                .filter(c -> c.getEmail() != null && c.getEmail().equals(request.getEmail()))
                .findFirst()
                .orElse(null);

        if (cliente == null) {
            return ResponseEntity.status(401).body("Credenciais invalidas");
        }

        // Verifica senha (mesmo que estejamos salvando em texto plano por divida tecnica anterior)
        // Se a senha no banco for hash, usa passwordEncoder.matches. Se for puro, usa equals.
        // Vamos assumir que as antigas sao puras e as novas serao hash.
        boolean senhaOk = false;
        if (cliente.getSenha() != null) {
             if (cliente.getSenha().startsWith("$2a$")) {
                 senhaOk = passwordEncoder.matches(request.getSenha(), cliente.getSenha());
             } else {
                 senhaOk = cliente.getSenha().equals(request.getSenha());
             }
        }

        if (!senhaOk) {
            return ResponseEntity.status(401).body("Credenciais invalidas");
        }

        Map<String, Object> extraClaims = new HashMap<>();
        extraClaims.put("role", "CLIENTE");
        extraClaims.put("clienteId", cliente.getId());
        
        String jwtToken = jwtService.generateToken(extraClaims, cliente.getEmail());
        
        return ResponseEntity.ok(new AuthResponse(jwtToken));
    }
    
    @PostMapping("/register")
    public ResponseEntity<?> register(@RequestBody Cliente cliente) {
        // Reutiliza logica de criacao mas ja com senha hasheada
        if (cliente.getSenha() != null) {
            cliente.setSenha(passwordEncoder.encode(cliente.getSenha()));
        }
        clienteRepository.save(cliente);
        return ResponseEntity.status(201).body("Cliente registrado com sucesso");
    }
}

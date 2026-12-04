package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.dto.EmprestimoRequest;
import br.com.ebc.core.emprestimo.Emprestimo;
import br.com.ebc.core.emprestimo.EmprestimoService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController("legacyEmprestimoController")
@RequestMapping("/legacy/emprestimos")
public class EmprestimoController {

    @Autowired
    private EmprestimoService emprestimoService;

    @PostMapping
    public ResponseEntity<?> solicitar(@RequestBody EmprestimoRequest request) {
        try {
            Emprestimo emp = emprestimoService.solicitar(request);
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

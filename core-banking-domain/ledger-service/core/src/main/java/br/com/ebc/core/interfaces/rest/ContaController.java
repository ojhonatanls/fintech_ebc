package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaService;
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

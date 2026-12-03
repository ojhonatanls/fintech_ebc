package br.com.ebc.core.conta;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/contas")
public class ContaController {

    @Autowired
    private ContaRepository contaRepository;

    @GetMapping("/{numero}")
    public Conta buscar(@PathVariable String numero) {
        return contaRepository.findByNumero(numero);
    }

    @GetMapping("/cliente/{clienteId}")
    public List<Conta> listarPorCliente(@PathVariable Long clienteId) {
        return contaRepository.findByClienteId(clienteId);
    }

    @PostMapping
    public Conta criar(@RequestBody Conta conta) {
        conta.setStatus("ATIVA");
        return contaRepository.save(conta);
    }
}

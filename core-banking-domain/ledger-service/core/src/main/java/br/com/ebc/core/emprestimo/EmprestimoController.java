package br.com.ebc.core.emprestimo;

import br.com.ebc.core.dto.EmprestimoRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/emprestimos")
public class EmprestimoController {

    @Autowired
    private EmprestimoService emprestimoService;

    @PostMapping
    public Emprestimo solicitar(@RequestBody EmprestimoRequest request) {
        return emprestimoService.solicitar(request);
    }

    @GetMapping("/cliente/{clienteId}")
    public List<Emprestimo> listar(@PathVariable Long clienteId) {
        return emprestimoRepository.findByClienteId(clienteId);
    }
    
    @Autowired
    private EmprestimoRepository emprestimoRepository;
}

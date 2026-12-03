package br.com.ebc.core.cartao;

import br.com.ebc.core.dto.CompraRequest;
import br.com.ebc.core.transacao.Transacao;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/cartoes")
public class CartaoController {

    @Autowired
    private CartaoService cartaoService;

    @GetMapping("/cliente/{clienteId}")
    public List<Cartao> listar(@PathVariable Long clienteId) {
        return cartaoService.listarPorCliente(clienteId);
    }

    @PostMapping("/comprar")
    public Transacao comprar(@RequestBody CompraRequest request) {
        return cartaoService.realizarCompra(request);
    }
}

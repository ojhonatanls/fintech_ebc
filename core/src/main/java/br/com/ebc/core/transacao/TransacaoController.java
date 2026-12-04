package br.com.ebc.core.transacao;

import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/extrato")
public class TransacaoController {

    @Autowired
    private TransacaoRepository transacaoRepository;

    @Autowired
    private ContaRepository contaRepository;

    @GetMapping("/{numero}")
    public List<Transacao> extrato(@PathVariable String numero) {
        Conta conta = contaRepository.findByNumero(numero);
        return transacaoRepository.findByContaOrigemIdOrContaDestinoId(conta.getId(), conta.getId());
    }
}

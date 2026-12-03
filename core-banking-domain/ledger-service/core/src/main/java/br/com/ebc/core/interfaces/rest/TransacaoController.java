package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/transacoes")
public class TransacaoController {

    @Autowired
    private TransacaoService transacaoService;

    @GetMapping("/extrato/{contaId}")
    public ResponseEntity<Page<Transacao>> extrato(
            @PathVariable Long contaId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(transacaoService.obterExtratoPaginado(contaId, page, size));
    }

    @GetMapping("/periodo/{contaId}")
    public ResponseEntity<List<Transacao>> porPeriodo(
            @PathVariable Long contaId,
            @RequestParam String inicio,
            @RequestParam String fim) {
        return ResponseEntity.ok(transacaoService.buscarPorPeriodo(contaId, inicio, fim));
    }
}

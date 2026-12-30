// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.cartao;

import br.com.ebc.core.dto.CompraRequest;
import br.com.ebc.core.transacao.Transacao;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/cartoes")
public class CartaoController {

    @Autowired
    private CartaoService cartaoService;

    @GetMapping("/cliente/{clienteId}")
    public ResponseEntity<List<Cartao>> listar(@PathVariable Long clienteId) {
        return ResponseEntity.ok(cartaoService.listarPorCliente(clienteId));
    }

    @PostMapping("/comprar")
    public ResponseEntity<?> comprar(@RequestBody CompraRequest request) {
        try {
            Transacao t = cartaoService.realizarCompra(request);
            return ResponseEntity.ok(t);
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @PostMapping("/solicitar")
    public ResponseEntity<Cartao> solicitar(@RequestParam Long clienteId, @RequestParam Long contaId, @RequestParam String tipo) {
        return ResponseEntity.ok(cartaoService.solicitarCartao(clienteId, contaId, tipo));
    }

    @PostMapping("/{id}/fechar-fatura")
    public ResponseEntity<String> fecharFatura(@PathVariable Long id) {
        cartaoService.fecharFatura(id);
        return ResponseEntity.ok("Fatura fechada com sucesso");
    }
    
    @PutMapping("/{id}/desbloquear")
    public ResponseEntity<String> desbloquear(@PathVariable Long id) {
        Cartao c = cartaoRepository.findById(id).orElseThrow();
        c.setStatus("ATIVO");
        cartaoRepository.save(c);
        return ResponseEntity.ok("Cartao desbloqueado");
    }

    @Autowired
    private CartaoRepository cartaoRepository;

    @Autowired
    private CartaoPreAutorizacaoService preAutorizacaoService;

    @PostMapping("/{cartaoId}/pre-autorizacoes")
    public ResponseEntity<CartaoPreAutorizacaoResponse> autorizar(
            @PathVariable Long cartaoId,
            @RequestBody CartaoPreAutorizacaoRequest request) {
        return ResponseEntity.ok(preAutorizacaoService.autorizar(cartaoId, request));
    }

    @PostMapping("/{cartaoId}/pre-autorizacoes/{retencaoId}/capturas")
    public ResponseEntity<CartaoPreAutorizacaoCaptura> capturar(
            @PathVariable Long cartaoId,
            @PathVariable java.util.UUID retencaoId,
            @RequestBody CartaoCapturaRequest request) {
        return ResponseEntity.ok(preAutorizacaoService.capturar(retencaoId, request));
    }

    @PostMapping("/{cartaoId}/pre-autorizacoes/{retencaoId}/cancelamentos")
    public ResponseEntity<CartaoPreAutorizacaoResponse> cancelar(
            @PathVariable Long cartaoId,
            @PathVariable java.util.UUID retencaoId,
            @RequestBody CartaoCancelarRetencaoRequest request) {
        return ResponseEntity.ok(preAutorizacaoService.cancelar(retencaoId, request));
    }

    @Autowired
    private CartaoContestacaoService contestacaoService;

    @PostMapping("/{cartaoId}/contestacoes")
    public ResponseEntity<CartaoContestacaoResponse> abrirContestacao(
            @PathVariable Long cartaoId,
            @RequestBody CartaoContestacaoRequest request) {
        return ResponseEntity.ok(contestacaoService.abrir(cartaoId, request));
    }

    @PostMapping("/contestacoes/{contestacaoId}/decisoes")
    public ResponseEntity<CartaoContestacaoResponse> decidirContestacao(
            @PathVariable java.util.UUID contestacaoId,
            @RequestBody CartaoContestacaoDecisaoRequest request) {
        return ResponseEntity.ok(contestacaoService.decidir(contestacaoId, request));
    }
}

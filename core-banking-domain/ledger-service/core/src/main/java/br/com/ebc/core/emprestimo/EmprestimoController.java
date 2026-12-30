// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.emprestimo;

import br.com.ebc.core.dto.EmprestimoRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/emprestimos")
public class EmprestimoController {

    @Autowired
    private EmprestimoService emprestimoService;

    @PostMapping
    public Emprestimo solicitar(
            @RequestBody EmprestimoRequest request,
            @AuthenticationPrincipal String email) {
        return emprestimoService.solicitar(request, email);
    }

    @GetMapping("/{emprestimoId}/parcelas")
    public List<Parcela> listarParcelas(
            @PathVariable Long emprestimoId,
            @AuthenticationPrincipal String email) {
        return emprestimoService.listarParcelas(emprestimoId, email);
    }

    @PostMapping("/{emprestimoId}/parcelas/{parcelaId}/pagamento")
    public PagamentoParcelaResponse pagarParcela(
            @PathVariable Long emprestimoId,
            @PathVariable Long parcelaId,
            @AuthenticationPrincipal String email) {
        return emprestimoService.pagarParcela(emprestimoId, parcelaId, email);
    }

    @GetMapping("/cliente/{clienteId}")
    public List<Emprestimo> listar(
            @PathVariable Long clienteId,
            @AuthenticationPrincipal String email) {
        return emprestimoService.listarPorClienteAutenticado(clienteId, email);
    }
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.interfaces.rest;

import br.com.ebc.core.application.usecases.ConsultarExtratoUseCase;
import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController("consultaTransacaoController")
@RequestMapping("/transacoes")
public class TransacaoController {

    @Autowired
    private TransacaoService transacaoService;

    @Autowired
    private ConsultarExtratoUseCase consultarExtratoUseCase;

    @Autowired
    private ClienteRepository clienteRepository;

    @GetMapping("/extrato/{contaId}")
    public ResponseEntity<?> extrato(
            @AuthenticationPrincipal String emailTitular,
            @PathVariable Long contaId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        try {
                return consultarExtratoUseCase.executar(emailTitular, contaId, page, size)
                        .<ResponseEntity<?>>map(ResponseEntity::ok)
                        .orElseGet(() -> ResponseEntity.notFound().build());
        } catch (BusinessException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @GetMapping("/periodo/{contaId}")
    public ResponseEntity<?> porPeriodo(
            @AuthenticationPrincipal String emailTitular,
            @PathVariable Long contaId,
            @RequestParam String inicio,
            @RequestParam String fim) {
        Cliente titular = localizarTitular(emailTitular);
        if (titular == null) {
            return ResponseEntity.notFound().build();
        }
        try {
            return ResponseEntity.ok(
                    transacaoService.buscarPorPeriodo(contaId, inicio, fim, titular.getId()));
        } catch (BusinessException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    private Cliente localizarTitular(String emailTitular) {
        if (emailTitular == null || emailTitular.isBlank()) {
            return null;
        }
        List<Cliente> titulares = clienteRepository.findByEmailIgnoreCase(emailTitular.trim());
        return titulares.size() == 1 ? titulares.get(0) : null;
    }
}

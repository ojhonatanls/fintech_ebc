// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.transacao;

import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Objects;

@RestController
@RequestMapping("/extrato")
public class TransacaoController {

    private final TransacaoRepository transacaoRepository;
    private final ContaRepository contaRepository;
    private final ClienteRepository clienteRepository;

    public TransacaoController(
            TransacaoRepository transacaoRepository,
            ContaRepository contaRepository,
            ClienteRepository clienteRepository) {
        this.transacaoRepository = transacaoRepository;
        this.contaRepository = contaRepository;
        this.clienteRepository = clienteRepository;
    }

    @GetMapping("/{numero}")
    public ResponseEntity<List<Transacao>> extrato(
            @AuthenticationPrincipal String email,
            @PathVariable String numero) {
        if (email == null || email.isBlank()) {
            return ResponseEntity.notFound().build();
        }

        List<Cliente> titulares = clienteRepository.findByEmailIgnoreCase(email.trim());
        if (titulares.size() != 1) {
            return ResponseEntity.notFound().build();
        }

        Conta conta = contaRepository.findByNumero(numero);
        if (conta == null || !Objects.equals(titulares.get(0).getId(), conta.getClienteId())) {
            return ResponseEntity.notFound().build();
        }

        return ResponseEntity.ok(
                transacaoRepository.findByContaOrigemIdOrContaDestinoId(conta.getId(), conta.getId()));
    }
}

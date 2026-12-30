// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.application.usecases;

import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoService;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

@Service
public class ConsultarExtratoUseCase {

    private final ClienteRepository clienteRepository;
    private final TransacaoService transacaoService;

    public ConsultarExtratoUseCase(
            ClienteRepository clienteRepository,
            TransacaoService transacaoService) {
        this.clienteRepository = clienteRepository;
        this.transacaoService = transacaoService;
    }

    public Optional<Page<Transacao>> executar(
            String emailTitular, Long contaId, int pagina, int tamanho) {
        if (emailTitular == null || emailTitular.isBlank()) {
            return Optional.empty();
        }

        List<Cliente> titulares = clienteRepository.findByEmailIgnoreCase(emailTitular.trim());
        if (titulares.size() != 1) {
            return Optional.empty();
        }

        return Optional.of(transacaoService.obterExtratoPaginado(
                contaId, pagina, tamanho, titulares.get(0).getId()));
    }
}

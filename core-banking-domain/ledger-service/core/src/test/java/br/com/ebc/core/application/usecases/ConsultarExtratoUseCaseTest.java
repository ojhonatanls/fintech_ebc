// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.application.usecases;

import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ConsultarExtratoUseCaseTest {

    @Mock
    private ClienteRepository clienteRepository;

    @Mock
    private TransacaoService transacaoService;

    @InjectMocks
    private ConsultarExtratoUseCase useCase;

    @Test
    void consultaExtratoUsandoTitularAutenticado() {
        Cliente titular = new Cliente();
        titular.setId(42L);
        Page<Transacao> extrato = new PageImpl<>(List.of(new Transacao()));
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.test")).thenReturn(List.of(titular));
        when(transacaoService.obterExtratoPaginado(9L, 1, 15, 42L)).thenReturn(extrato);

        Optional<Page<Transacao>> resultado = useCase.executar(" cliente@ebc.test ", 9L, 1, 15);

        assertEquals(extrato, resultado.orElseThrow());
        verify(transacaoService).obterExtratoPaginado(9L, 1, 15, 42L);
    }

    @Test
    void retornaAusenciaQuandoNaoHaTitularAutenticado() {
        Optional<Page<Transacao>> resultado = useCase.executar(" ", 9L, 0, 20);

        assertTrue(resultado.isEmpty());
        verifyNoInteractions(clienteRepository, transacaoService);
    }
}

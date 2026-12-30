// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.transacao;

import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TransacaoServiceTest {

    @Mock
    private TransacaoRepository transacaoRepository;

    @Mock
    private ContaRepository contaRepository;

    @InjectMocks
    private TransacaoService transacaoService;

    @Test
    void extratoPaginadoAplicaFiltroDaContaEOrdemDeterministica() {
        Conta conta = conta(31L, 77L);
        Transacao transacao = new Transacao();
        Page<Transacao> pagina = new PageImpl<>(List.of(transacao));
        when(contaRepository.findById(31L)).thenReturn(Optional.of(conta));
        when(transacaoRepository.buscarExtratoPorConta(any(), any())).thenReturn(pagina);

        Page<Transacao> resultado = transacaoService.obterExtratoPaginado(31L, 2, 25, 77L);

        assertEquals(pagina, resultado);
        var pageableCaptor = org.mockito.ArgumentCaptor.forClass(Pageable.class);
        verify(transacaoRepository).buscarExtratoPorConta(org.mockito.ArgumentMatchers.eq(31L),
                pageableCaptor.capture());
        assertEquals(2, pageableCaptor.getValue().getPageNumber());
        assertEquals(25, pageableCaptor.getValue().getPageSize());
        assertEquals(Sort.Direction.DESC,
                pageableCaptor.getValue().getSort().getOrderFor("criadoEm").getDirection());
        assertEquals(Sort.Direction.ASC,
                pageableCaptor.getValue().getSort().getOrderFor("id").getDirection());
    }

    @Test
    void impedeConsultaDaContaDeOutroTitular() {
        when(contaRepository.findById(31L)).thenReturn(Optional.of(conta(31L, 88L)));

        assertThrows(BusinessException.class,
                () -> transacaoService.obterExtratoPaginado(31L, 0, 20, 77L));
        verifyNoInteractions(transacaoRepository);
    }

    @Test
    void filtraPeriodoInclusivoPeloDiaFinalEPorContaDeOrigemOuDestino() {
        Conta conta = conta(31L, 77L);
        when(contaRepository.findById(31L)).thenReturn(Optional.of(conta));
        when(transacaoRepository.buscarPorContaEPeriodo(
                org.mockito.ArgumentMatchers.eq(31L), any(LocalDateTime.class), any(LocalDateTime.class)))
                .thenReturn(List.of());

        transacaoService.buscarPorPeriodo(31L, "2026-03-01", "2026-03-31", 77L);

        verify(transacaoRepository).buscarPorContaEPeriodo(
                31L,
                LocalDateTime.parse("2026-03-01T00:00:00"),
                LocalDateTime.parse("2026-04-01T00:00:00"));
    }

    @Test
    void rejeitaIntervaloInvalidoSemConsultarTransacoes() {
        when(contaRepository.findById(31L)).thenReturn(Optional.of(conta(31L, 77L)));

        assertThrows(BusinessException.class,
                () -> transacaoService.buscarPorPeriodo(31L, "2026-04-01", "2026-03-31", 77L));
        verify(transacaoRepository, never()).buscarPorContaEPeriodo(any(), any(), any());
    }

    @Test
    void rejeitaPaginacaoForaDosLimites() {
        when(contaRepository.findById(31L)).thenReturn(Optional.of(conta(31L, 77L)));

        assertThrows(BusinessException.class,
                () -> transacaoService.obterExtratoPaginado(31L, 0, 101, 77L));
        verifyNoInteractions(transacaoRepository);
    }

    private Conta conta(Long id, Long clienteId) {
        Conta conta = new Conta();
        conta.setId(id);
        conta.setClienteId(clienteId);
        return conta;
    }
}

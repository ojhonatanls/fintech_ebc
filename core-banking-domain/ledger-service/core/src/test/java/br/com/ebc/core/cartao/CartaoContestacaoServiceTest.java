// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.cartao;

import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.ledger.LancamentoContabilService;
import br.com.ebc.core.ledger.OutboxEventService;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CartaoContestacaoServiceTest {
    @Mock
    private CartaoRepository cartaoRepository;
    @Mock
    private CartaoContestacaoRepository contestacaoRepository;
    @Mock
    private TransacaoRepository transacaoRepository;
    @Mock
    private LancamentoContabilService lancamentoContabilService;
    @Mock
    private OutboxEventService outboxEventService;

    @InjectMocks
    private CartaoContestacaoService service;

    @Test
    void abreContestacaoSobreCompraConcluida() {
        UUID chave = UUID.randomUUID();
        Cartao cartao = cartao(new BigDecimal("500.00"));
        Transacao original = compra(new BigDecimal("300.00"));
        when(contestacaoRepository.findByChaveIdempotencia(chave)).thenReturn(Optional.empty());
        when(cartaoRepository.findById(31L)).thenReturn(Optional.of(cartao));
        when(transacaoRepository.findById(501L)).thenReturn(Optional.of(original));
        when(contestacaoRepository.save(any())).thenAnswer(invocation -> {
            CartaoContestacao contestacao = invocation.getArgument(0);
            contestacao.setId(91L);
            return contestacao;
        });

        CartaoContestacaoResponse resposta = service.abrir(
                31L,
                new CartaoContestacaoRequest(
                        501L, new BigDecimal("75.00"), "Compra nao reconhecida", chave));

        assertEquals(new BigDecimal("75.00"), resposta.valor());
        assertEquals(CartaoContestacao.ABERTA, resposta.status());
        assertEquals(501L, resposta.transacaoOriginalId());
    }

    @Test
    void rejeitaValorMaiorQueCompraOriginal() {
        UUID chave = UUID.randomUUID();
        Cartao cartao = cartao(new BigDecimal("500.00"));
        Transacao original = compra(new BigDecimal("300.00"));
        when(contestacaoRepository.findByChaveIdempotencia(chave)).thenReturn(Optional.empty());
        when(cartaoRepository.findById(31L)).thenReturn(Optional.of(cartao));
        when(transacaoRepository.findById(501L)).thenReturn(Optional.of(original));

        assertThrows(BusinessException.class, () -> service.abrir(
                31L,
                new CartaoContestacaoRequest(
                        501L, new BigDecimal("301.00"), "Fraude", chave)));

        verify(contestacaoRepository, never()).save(any());
    }

    @Test
    void repeticaoComMesmaChaveRetornaContestacaoExistente() {
        UUID chave = UUID.randomUUID();
        CartaoContestacao existente = contestacao(chave, new BigDecimal("75.00"));
        when(contestacaoRepository.findByChaveIdempotencia(chave))
                .thenReturn(Optional.of(existente));

        CartaoContestacaoResponse resposta = service.abrir(
                31L,
                new CartaoContestacaoRequest(
                        501L, new BigDecimal("75.00"), "Compra nao reconhecida", chave));

        assertEquals(existente.getContestacaoId(), resposta.contestacaoId());
        assertEquals(CartaoContestacao.ABERTA, resposta.status());
        verify(contestacaoRepository, never()).save(any());
        verify(transacaoRepository, never()).findById(any());
    }

    @Test
    void decisaoAceitaReduzSaldoECriaLancamentoDeEstorno() {
        UUID contestacaoId = UUID.randomUUID();
        CartaoContestacao contestacao = contestacao(UUID.randomUUID(), new BigDecimal("75.00"));
        contestacao.setContestacaoId(contestacaoId);
        Cartao cartao = cartao(new BigDecimal("500.00"));
        when(contestacaoRepository.findByContestacaoIdForUpdate(contestacaoId))
                .thenReturn(Optional.of(contestacao));
        when(cartaoRepository.findById(31L)).thenReturn(Optional.of(cartao));
        when(transacaoRepository.save(any())).thenAnswer(invocation -> {
            Transacao transacao = invocation.getArgument(0);
            transacao.setId(601L);
            return transacao;
        });
        when(contestacaoRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        CartaoContestacaoResponse resposta = service.decidir(
                contestacaoId,
                new CartaoContestacaoDecisaoRequest(true, "Estorno aprovado"));

        assertEquals(CartaoContestacao.ACEITA, resposta.status());
        assertEquals(new BigDecimal("425.00"), cartao.getSaldoDevedor());
        verify(lancamentoContabilService).registrarOperacaoContabil(
                any(), any(), any(), any());
        verify(outboxEventService).enfileirarTransacao(any(), any());
    }

    @Test
    void decisaoNegadaNaoCriaEstornoNemAlteraSaldo() {
        UUID contestacaoId = UUID.randomUUID();
        CartaoContestacao contestacao = contestacao(UUID.randomUUID(), new BigDecimal("75.00"));
        contestacao.setContestacaoId(contestacaoId);
        when(contestacaoRepository.findByContestacaoIdForUpdate(contestacaoId))
                .thenReturn(Optional.of(contestacao));
        when(contestacaoRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        CartaoContestacaoResponse resposta = service.decidir(
                contestacaoId,
                new CartaoContestacaoDecisaoRequest(false, "Sem evidencia"));

        assertEquals(CartaoContestacao.NEGADA, resposta.status());
        verify(transacaoRepository, never()).save(any());
        verify(cartaoRepository, never()).save(any());
        verify(lancamentoContabilService, never()).registrarOperacaoContabil(
                any(), any(), any(), any());
    }

    private Cartao cartao(BigDecimal saldoDevedor) {
        Cartao cartao = new Cartao();
        cartao.setId(31L);
        cartao.setClienteId(7L);
        cartao.setContaId(41L);
        cartao.setTipo("CREDITO");
        cartao.setStatus("ATIVO");
        cartao.setSaldoDevedor(saldoDevedor);
        cartao.setLimite(new BigDecimal("1000.00"));
        return cartao;
    }

    private Transacao compra(BigDecimal valor) {
        Transacao transacao = new Transacao();
        transacao.setId(501L);
        transacao.setCartaoId(31L);
        transacao.setContaOrigemId(41L);
        transacao.setTipo("COMPRA_CARTAO_CREDITO");
        transacao.setStatus("CONCLUIDA");
        transacao.setValor(valor);
        transacao.setCriadoEm(LocalDateTime.now());
        return transacao;
    }

    private CartaoContestacao contestacao(UUID chave, BigDecimal valor) {
        CartaoContestacao contestacao = new CartaoContestacao();
        contestacao.setId(91L);
        contestacao.setContestacaoId(UUID.randomUUID());
        contestacao.setChaveIdempotencia(chave);
        contestacao.setTransacaoOriginalId(501L);
        contestacao.setCartaoId(31L);
        contestacao.setValor(valor);
        contestacao.setMotivo("Compra nao reconhecida");
        contestacao.setStatus(CartaoContestacao.ABERTA);
        contestacao.setAbertaEm(LocalDateTime.now());
        return contestacao;
    }
}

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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CartaoPreAutorizacaoServiceTest {
    @Mock
    private CartaoRepository cartaoRepository;
    @Mock
    private CartaoPreAutorizacaoRepository retencaoRepository;
    @Mock
    private CartaoPreAutorizacaoCapturaRepository capturaRepository;
    @Mock
    private TransacaoRepository transacaoRepository;
    @Mock
    private LancamentoContabilService lancamentoContabilService;
    @Mock
    private OutboxEventService outboxEventService;

    @InjectMocks
    private CartaoPreAutorizacaoService service;

    @Test
    void reservaValorEReduzLimiteDisponivel() {
        Cartao cartao = cartao(new BigDecimal("1000.00"), new BigDecimal("100.00"));
        when(cartaoRepository.findById(31L)).thenReturn(Optional.of(cartao));
        when(retencaoRepository.findByChaveRede("rede-123")).thenReturn(Optional.empty());
        when(retencaoRepository.findByRetencaoId(any())).thenReturn(Optional.empty());
        when(retencaoRepository.save(any())).thenAnswer(invocation -> {
            CartaoPreAutorizacao retencao = invocation.getArgument(0);
            retencao.setId(91L);
            return retencao;
        });

        CartaoPreAutorizacaoResponse resposta = service.autorizar(
                31L,
                new CartaoPreAutorizacaoRequest(
                        new BigDecimal("250.00"),
                        "rede-123",
                        "Hotel",
                        UUID.fromString("11111111-1111-1111-1111-111111111111"),
                        600));

        assertEquals(new BigDecimal("350.00"), cartao.getSaldoDevedor());
        assertEquals(new BigDecimal("250.00"), resposta.valorAutorizado());
        assertEquals(CartaoPreAutorizacao.ABERTA, resposta.status());
        verify(cartaoRepository).save(cartao);
    }

    @Test
    void rejeitaReservaQuandoLimiteInsuficiente() {
        Cartao cartao = cartao(new BigDecimal("500.00"), new BigDecimal("480.00"));
        when(cartaoRepository.findById(31L)).thenReturn(Optional.of(cartao));
        assertThrows(BusinessException.class, () -> service.autorizar(
                31L,
                new CartaoPreAutorizacaoRequest(
                        new BigDecimal("50.00"),
                        "rede-124",
                        "Compra",
                        UUID.randomUUID(),
                        600)));

        verify(retencaoRepository, never()).save(any());
    }

    @Test
    void repeticaoComMesmaChaveNaoDuplicaRetencao() {
        UUID chave = UUID.fromString("22222222-2222-2222-2222-222222222222");
        Cartao cartao = cartao(new BigDecimal("1000.00"), new BigDecimal("100.00"));
        CartaoPreAutorizacao existente = retencao(chave, new BigDecimal("250.00"));
        when(cartaoRepository.findById(31L)).thenReturn(Optional.of(cartao));
        when(retencaoRepository.findByRetencaoId(chave)).thenReturn(Optional.of(existente));

        CartaoPreAutorizacaoResponse resposta = service.autorizar(
                31L,
                new CartaoPreAutorizacaoRequest(
                        new BigDecimal("250.00"),
                        "rede-125",
                        "Combustivel",
                        chave,
                        600));

        assertEquals(chave, resposta.retencaoId());
        assertEquals(CartaoPreAutorizacao.ABERTA, resposta.status());
        verify(retencaoRepository, never()).save(any());
        verify(cartaoRepository, never()).save(any());
    }

    @Test
    void capturaParcialCriaLancamentoEIdempotencia() {
        UUID retencaoId = UUID.fromString("33333333-3333-3333-3333-333333333333");
        UUID capturaId = UUID.fromString("44444444-4444-4444-4444-444444444444");
        CartaoPreAutorizacao retencao = retencao(retencaoId, new BigDecimal("250.00"));
        Cartao cartao = cartao(new BigDecimal("1000.00"), new BigDecimal("250.00"));
        when(capturaRepository.findByCapturaId(capturaId)).thenReturn(Optional.empty());
        when(retencaoRepository.findByRetencaoIdForUpdate(retencaoId))
                .thenReturn(Optional.of(retencao));
        when(cartaoRepository.findById(31L)).thenReturn(Optional.of(cartao));
        when(retencaoRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(transacaoRepository.save(any())).thenAnswer(invocation -> {
            Transacao transacao = invocation.getArgument(0);
            transacao.setId(501L);
            return transacao;
        });
        when(capturaRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        CartaoPreAutorizacaoCaptura captura = service.capturar(
                retencaoId,
                new CartaoCapturaRequest(new BigDecimal("100.00"), capturaId));

        assertEquals(new BigDecimal("100.00"), captura.getValor());
        assertEquals(new BigDecimal("100.00"), retencao.getValorCapturado());
        assertEquals(CartaoPreAutorizacao.PARCIALMENTE_CAPTURADA, retencao.getStatus());
        assertEquals(new BigDecimal("150.00"), retencao.restante());
        verify(lancamentoContabilService).registrarOperacaoContabil(
                any(), any(), any(), any());
        verify(outboxEventService).enfileirarTransacao(any(), any());
    }

    @Test
    void capturaRepetidaRetornaReciboSemNovoLancamento() {
        UUID retencaoId = UUID.fromString("55555555-5555-5555-5555-555555555555");
        UUID capturaId = UUID.fromString("66666666-6666-6666-6666-666666666666");
        CartaoPreAutorizacao retencao = retencao(retencaoId, new BigDecimal("250.00"));
        retencao.setId(91L);
        CartaoPreAutorizacaoCaptura anterior = new CartaoPreAutorizacaoCaptura();
        anterior.setRetencaoId(91L);
        anterior.setCapturaId(capturaId);
        anterior.setValor(new BigDecimal("100.00"));
        anterior.setCapturadaEm(LocalDateTime.now());
        when(capturaRepository.findByCapturaId(capturaId)).thenReturn(Optional.of(anterior));
        when(retencaoRepository.findByRetencaoIdForUpdate(retencaoId))
                .thenReturn(Optional.of(retencao));

        CartaoPreAutorizacaoCaptura resposta = service.capturar(
                retencaoId,
                new CartaoCapturaRequest(new BigDecimal("100.00"), capturaId));

        assertEquals(capturaId, resposta.getCapturaId());
        assertEquals(new BigDecimal("100.00"), resposta.getValor());
        verify(transacaoRepository, never()).save(any());
    }

    @Test
    void cancelamentoAbertoLiberaSaldoRetido() {
        UUID retencaoId = UUID.fromString("77777777-7777-7777-7777-777777777777");
        CartaoPreAutorizacao retencao = retencao(retencaoId, new BigDecimal("250.00"));
        Cartao cartao = cartao(new BigDecimal("1000.00"), new BigDecimal("250.00"));
        when(retencaoRepository.findByRetencaoIdForUpdate(retencaoId))
                .thenReturn(Optional.of(retencao));
        when(cartaoRepository.findById(31L)).thenReturn(Optional.of(cartao));
        when(retencaoRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        CartaoPreAutorizacaoResponse resposta = service.cancelar(
                retencaoId, new CartaoCancelarRetencaoRequest("Pedido cancelado"));

        assertEquals(CartaoPreAutorizacao.CANCELADA, resposta.status());
        assertEquals(BigDecimal.ZERO.setScale(2), cartao.getSaldoDevedor());
        verify(cartaoRepository).save(cartao);
    }

    private Cartao cartao(BigDecimal limite, BigDecimal saldoDevedor) {
        Cartao cartao = new Cartao();
        cartao.setId(31L);
        cartao.setContaId(41L);
        cartao.setLimite(limite);
        cartao.setSaldoDevedor(saldoDevedor);
        cartao.setStatus("ATIVO");
        cartao.setTipo("CREDITO");
        return cartao;
    }

    private CartaoPreAutorizacao retencao(UUID retencaoId, BigDecimal valor) {
        CartaoPreAutorizacao retencao = new CartaoPreAutorizacao();
        retencao.setId(91L);
        retencao.setRetencaoId(retencaoId);
        retencao.setCartaoId(31L);
        retencao.setChaveRede("rede-" + retencaoId);
        retencao.setValorAutorizado(valor);
        retencao.setValorCapturado(BigDecimal.ZERO.setScale(2));
        retencao.setStatus(CartaoPreAutorizacao.ABERTA);
        retencao.setExpiraEm(LocalDateTime.now().plusMinutes(600));
        retencao.setCriadoEm(LocalDateTime.now());
        retencao.setAtualizadoEm(LocalDateTime.now());
        retencao.setVersao(1);
        return retencao;
    }
}

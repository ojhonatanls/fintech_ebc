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
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CartaoPreAutorizacaoServiceTest {
    private static final List<String> STATUS_RETENCAO_ATIVA = List.of(
            CartaoPreAutorizacao.ABERTA,
            CartaoPreAutorizacao.PARCIALMENTE_CAPTURADA);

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
        when(cartaoRepository.findByIdForUpdate(31L)).thenReturn(Optional.of(cartao));
        when(retencaoRepository.findVencidasPorCartaoForUpdate(
                eq(31L), eq(STATUS_RETENCAO_ATIVA), any(LocalDateTime.class)))
                .thenReturn(List.of());
        when(retencaoRepository.findByChaveRede("rede-123")).thenReturn(Optional.empty());
        when(retencaoRepository.findByRetencaoId(any(UUID.class)))
                .thenReturn(Optional.empty());
        when(retencaoRepository.save(any(CartaoPreAutorizacao.class))).thenAnswer(invocation -> {
            CartaoPreAutorizacao retencao =
                    invocation.getArgument(0, CartaoPreAutorizacao.class);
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
        when(cartaoRepository.findByIdForUpdate(31L)).thenReturn(Optional.of(cartao));
        when(retencaoRepository.findVencidasPorCartaoForUpdate(
                eq(31L), eq(STATUS_RETENCAO_ATIVA), any(LocalDateTime.class)))
                .thenReturn(List.of());
        assertThrows(BusinessException.class, () -> service.autorizar(
                31L,
                new CartaoPreAutorizacaoRequest(
                        new BigDecimal("50.00"),
                        "rede-124",
                        "Compra",
                        UUID.randomUUID(),
                        600)));

        verify(retencaoRepository, never()).save(any(CartaoPreAutorizacao.class));
    }

    @Test
    void repeticaoComMesmaChaveNaoDuplicaRetencao() {
        UUID chave = UUID.fromString("22222222-2222-2222-2222-222222222222");
        Cartao cartao = cartao(new BigDecimal("1000.00"), new BigDecimal("100.00"));
        CartaoPreAutorizacao existente = retencao(chave, new BigDecimal("250.00"));
        when(cartaoRepository.findByIdForUpdate(31L)).thenReturn(Optional.of(cartao));
        when(retencaoRepository.findVencidasPorCartaoForUpdate(
                eq(31L), eq(STATUS_RETENCAO_ATIVA), any(LocalDateTime.class)))
                .thenReturn(List.of());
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
        verify(retencaoRepository, never()).save(any(Cartao.class));
        verify(cartaoRepository, never()).save(any(Cartao.class));
    }

    @Test
    void capturaParcialCriaLancamentoEIdempotencia() {
        UUID retencaoId = UUID.fromString("33333333-3333-3333-3333-333333333333");
        UUID capturaId = UUID.fromString("44444444-4444-4444-4444-444444444444");
        String riskDigest = "f".repeat(64);
        CartaoPreAutorizacao retencao = retencao(retencaoId, new BigDecimal("250.00"));
        Cartao cartao = cartao(new BigDecimal("1000.00"), new BigDecimal("250.00"));
        when(capturaRepository.findByCapturaId(capturaId)).thenReturn(Optional.empty());
        when(retencaoRepository.findByRetencaoId(retencaoId))
                .thenReturn(Optional.of(retencao));
        when(retencaoRepository.findByRetencaoIdForUpdate(retencaoId))
                .thenReturn(Optional.of(retencao));
        when(cartaoRepository.findByIdForUpdate(31L)).thenReturn(Optional.of(cartao));
        when(retencaoRepository.save(any(CartaoPreAutorizacao.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(transacaoRepository.save(any(Transacao.class))).thenAnswer(invocation -> {
            Transacao transacao = invocation.getArgument(0, Transacao.class);
            transacao.setId(501L);
            return transacao;
        });
        when(capturaRepository.save(any(CartaoPreAutorizacaoCaptura.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        CartaoPreAutorizacaoCaptura captura = service.capturar(
                retencaoId,
                new CartaoCapturaRequest(
                        new BigDecimal("100.00"), capturaId, riskDigest));

        assertEquals(new BigDecimal("100.00"), captura.getValor());
        assertEquals(riskDigest, captura.getRiskAssessmentDigest());
        assertEquals(new BigDecimal("100.00"), retencao.getValorCapturado());
        assertEquals(CartaoPreAutorizacao.PARCIALMENTE_CAPTURADA, retencao.getStatus());
        assertEquals(new BigDecimal("150.00"), retencao.restante());
        org.mockito.ArgumentCaptor<Transacao> transacaoCaptor =
                org.mockito.ArgumentCaptor.forClass(Transacao.class);
        verify(transacaoRepository).save(transacaoCaptor.capture());
        assertEquals(riskDigest, transacaoCaptor.getValue().getRiskAssessmentDigest());
        verify(lancamentoContabilService).registrarOperacaoContabil(
                any(Transacao.class), any(BigDecimal.class), anyString(), anyString());
        verify(outboxEventService).enfileirarTransacao(anyString(), any(Transacao.class));
    }

    @Test
    void rejeitaDigestDeRiscoMalformadoAntesDeAlterarCaptura() {
        UUID retencaoId = UUID.fromString("45454545-4545-4545-4545-454545454545");
        UUID capturaId = UUID.fromString("46464646-4646-4646-4646-464646464646");

        assertThrows(BusinessException.class, () -> service.capturar(
                retencaoId,
                new CartaoCapturaRequest(
                        new BigDecimal("0.01"), capturaId, "sha256-invalid")));

        verify(capturaRepository, never()).findByCapturaId(any(UUID.class));
        verify(transacaoRepository, never()).save(any(Transacao.class));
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
        anterior.setRiskAssessmentDigest("e".repeat(64));
        when(capturaRepository.findByCapturaId(capturaId)).thenReturn(Optional.of(anterior));
        when(retencaoRepository.findByRetencaoId(retencaoId))
                .thenReturn(Optional.of(retencao));

        CartaoPreAutorizacaoCaptura resposta = service.capturar(
                retencaoId,
                new CartaoCapturaRequest(
                        new BigDecimal("100.00"), capturaId, "e".repeat(64)));

        assertEquals(capturaId, resposta.getCapturaId());
        assertEquals(new BigDecimal("100.00"), resposta.getValor());
        assertEquals("e".repeat(64), resposta.getRiskAssessmentDigest());
        assertThrows(BusinessException.class, () -> service.capturar(
                retencaoId,
                new CartaoCapturaRequest(
                        new BigDecimal("100.00"), capturaId, "f".repeat(64))));
        verify(transacaoRepository, never()).save(any(Transacao.class));
    }

    @Test
    void cancelamentoAbertoLiberaSaldoRetido() {
        UUID retencaoId = UUID.fromString("77777777-7777-7777-7777-777777777777");
        CartaoPreAutorizacao retencao = retencao(retencaoId, new BigDecimal("250.00"));
        Cartao cartao = cartao(new BigDecimal("1000.00"), new BigDecimal("250.00"));
        when(retencaoRepository.findByRetencaoId(retencaoId))
                .thenReturn(Optional.of(retencao));
        when(retencaoRepository.findByRetencaoIdForUpdate(retencaoId))
                .thenReturn(Optional.of(retencao));
        when(cartaoRepository.findByIdForUpdate(31L)).thenReturn(Optional.of(cartao));
        when(retencaoRepository.save(any(CartaoPreAutorizacao.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        CartaoPreAutorizacaoResponse resposta = service.cancelar(
                retencaoId, new CartaoCancelarRetencaoRequest("Pedido cancelado"));

        assertEquals(CartaoPreAutorizacao.CANCELADA, resposta.status());
        assertEquals(BigDecimal.ZERO.setScale(2), cartao.getSaldoDevedor());
        verify(cartaoRepository).save(cartao);
    }

    @Test
    void expiracaoLiberaRetencaoAbertaEPublicaEventoIdempotente() {
        UUID retencaoId = UUID.fromString("88888888-8888-8888-8888-888888888888");
        CartaoPreAutorizacao retencao = retencao(
                retencaoId,
                new BigDecimal("250.00"));
        retencao.setExpiraEm(LocalDateTime.now().minusSeconds(1));
        Cartao cartao = cartao(new BigDecimal("1000.00"), new BigDecimal("250.00"));
        when(retencaoRepository
                .findByStatusInAndExpiraEmLessThanEqualOrderByExpiraEmAscIdAsc(
                        eq(STATUS_RETENCAO_ATIVA),
                        any(LocalDateTime.class),
                        eq(PageRequest.of(0, 100))))
                .thenReturn(List.of(retencao))
                .thenReturn(List.of());
        when(cartaoRepository.findByIdForUpdate(31L))
                .thenReturn(Optional.of(cartao));
        when(retencaoRepository.findByRetencaoIdForUpdate(retencaoId))
                .thenReturn(Optional.of(retencao));

        assertEquals(1, service.expirarRetencoesVencidas());
        assertEquals(0, service.expirarRetencoesVencidas());

        assertEquals(CartaoPreAutorizacao.EXPIRADA, retencao.getStatus());
        assertEquals(new BigDecimal("0.00"), cartao.getSaldoDevedor());
        org.mockito.ArgumentCaptor<String> payload =
                org.mockito.ArgumentCaptor.forClass(String.class);
        verify(outboxEventService).enfileirar(
                eq("CARTAO_PRE_AUTORIZACAO_EXPIRADA"),
                eq(91L),
                payload.capture());
        assertTrue(payload.getValue().contains("\"valorLiberado\":\"250.00\""));
        assertEquals(2, retencao.getVersao());
    }

    @Test
    void expiracaoDeCapturaParcialLiberaSomenteOValorNaoCapturado() {
        UUID retencaoId = UUID.fromString("99999999-9999-9999-9999-999999999999");
        CartaoPreAutorizacao retencao = retencao(
                retencaoId,
                new BigDecimal("250.00"));
        retencao.setValorCapturado(new BigDecimal("100.00"));
        retencao.setStatus(CartaoPreAutorizacao.PARCIALMENTE_CAPTURADA);
        retencao.setExpiraEm(LocalDateTime.now().minusSeconds(1));
        Cartao cartao = cartao(new BigDecimal("1000.00"), new BigDecimal("250.00"));
        when(retencaoRepository
                .findByStatusInAndExpiraEmLessThanEqualOrderByExpiraEmAscIdAsc(
                        eq(STATUS_RETENCAO_ATIVA),
                        any(LocalDateTime.class),
                        eq(PageRequest.of(0, 100))))
                .thenReturn(List.of(retencao));
        when(cartaoRepository.findByIdForUpdate(31L))
                .thenReturn(Optional.of(cartao));
        when(retencaoRepository.findByRetencaoIdForUpdate(retencaoId))
                .thenReturn(Optional.of(retencao));

        assertEquals(1, service.expirarRetencoesVencidas());

        assertEquals(CartaoPreAutorizacao.EXPIRADA, retencao.getStatus());
        assertEquals(new BigDecimal("100.00"), retencao.getValorCapturado());
        assertEquals(new BigDecimal("100.00"), cartao.getSaldoDevedor());
        verify(outboxEventService).enfileirar(
                eq("CARTAO_PRE_AUTORIZACAO_EXPIRADA"),
                eq(91L),
                org.mockito.ArgumentMatchers.argThat(payload ->
                        payload.contains("\"valorLiberado\":\"150.00\"")
                                && payload.contains("\"valorCapturado\":\"100.00\"")));
    }

    @Test
    void novaAutorizacaoRecuperaLimiteDeRetencoesVencidasDoCartao() {
        UUID vencidaId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        UUID novaRetencaoId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
        CartaoPreAutorizacao vencida = retencao(vencidaId, new BigDecimal("250.00"));
        vencida.setExpiraEm(LocalDateTime.now().minusSeconds(1));
        Cartao cartao = cartao(new BigDecimal("1000.00"), new BigDecimal("250.00"));
        when(cartaoRepository.findByIdForUpdate(31L)).thenReturn(Optional.of(cartao));
        when(retencaoRepository.findVencidasPorCartaoForUpdate(
                eq(31L), eq(STATUS_RETENCAO_ATIVA), any(LocalDateTime.class)))
                .thenReturn(List.of(vencida));
        when(retencaoRepository.findByRetencaoId(novaRetencaoId))
                .thenReturn(Optional.empty());
        when(retencaoRepository.findByChaveRede("rede-nova"))
                .thenReturn(Optional.empty());
        when(retencaoRepository.save(any(CartaoPreAutorizacao.class)))
                .thenAnswer(invocation -> {
            CartaoPreAutorizacao salva =
                    invocation.getArgument(0, CartaoPreAutorizacao.class);
            if (salva.getId() == null) {
                salva.setId(92L);
            }
            return salva;
        });

        CartaoPreAutorizacaoResponse resposta = service.autorizar(
                31L,
                new CartaoPreAutorizacaoRequest(
                        new BigDecimal("100.00"),
                        "rede-nova",
                        "Compra",
                        novaRetencaoId,
                        60));

        assertEquals(new BigDecimal("100.00"), cartao.getSaldoDevedor());
        assertEquals(CartaoPreAutorizacao.EXPIRADA, vencida.getStatus());
        assertEquals(novaRetencaoId, resposta.retencaoId());
        verify(outboxEventService).enfileirar(
                eq("CARTAO_PRE_AUTORIZACAO_EXPIRADA"),
                eq(91L),
                anyString());
    }

    @Test
    void capturasSequenciaisEsgotamRetencaoSemCriarValor() {
        UUID retencaoId = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
        UUID captura1 = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
        UUID captura2 = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee");
        String digest1 = "a".repeat(64);
        String digest2 = "b".repeat(64);
        CartaoPreAutorizacao retencao = retencao(retencaoId, new BigDecimal("100.00"));
        Cartao cartao = cartao(new BigDecimal("1000.00"), new BigDecimal("100.00"));
        when(capturaRepository.findByCapturaId(captura1)).thenReturn(Optional.empty());
        when(capturaRepository.findByCapturaId(captura2)).thenReturn(Optional.empty());
        when(retencaoRepository.findByRetencaoId(retencaoId))
                .thenReturn(Optional.of(retencao));
        when(retencaoRepository.findByRetencaoIdForUpdate(retencaoId))
                .thenReturn(Optional.of(retencao));
        when(cartaoRepository.findByIdForUpdate(31L)).thenReturn(Optional.of(cartao));
        when(retencaoRepository.save(any(CartaoPreAutorizacao.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(transacaoRepository.save(any(Transacao.class))).thenAnswer(invocation -> {
            Transacao transacao = invocation.getArgument(0, Transacao.class);
            if (transacao.getId() == null) {
                transacao.setId(transacao.getChaveIdempotencia().getLeastSignificantBits() & 0xffff);
            }
            return transacao;
        });
        when(capturaRepository.save(any(CartaoPreAutorizacaoCaptura.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        service.capturar(retencaoId, new CartaoCapturaRequest(
                new BigDecimal("60.00"), captura1, digest1));
        assertEquals(CartaoPreAutorizacao.PARCIALMENTE_CAPTURADA, retencao.getStatus());
        assertEquals(new BigDecimal("40.00"), retencao.restante());

        service.capturar(retencaoId, new CartaoCapturaRequest(
                new BigDecimal("40.00"), captura2, digest2));
        assertEquals(CartaoPreAutorizacao.CAPTURADA, retencao.getStatus());
        assertEquals(new BigDecimal("0.00"), retencao.restante());
        assertEquals(new BigDecimal("100.00"), retencao.getValorCapturado());
        verify(transacaoRepository, times(2)).save(any(Transacao.class));
        verify(lancamentoContabilService, times(2)).registrarOperacaoContabil(
                any(Transacao.class), any(BigDecimal.class), anyString(), anyString());
    }

    @Test
    void rejeitaCapturaQueExcedeRestanteAposParcial() {
        UUID retencaoId = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff");
        UUID capturaId = UUID.fromString("12121212-1212-1212-1212-121212121212");
        CartaoPreAutorizacao retencao = retencao(retencaoId, new BigDecimal("50.00"));
        retencao.setValorCapturado(new BigDecimal("30.00"));
        retencao.setStatus(CartaoPreAutorizacao.PARCIALMENTE_CAPTURADA);
        Cartao cartao = cartao(new BigDecimal("1000.00"), new BigDecimal("50.00"));
        when(capturaRepository.findByCapturaId(capturaId)).thenReturn(Optional.empty());
        when(retencaoRepository.findByRetencaoId(retencaoId))
                .thenReturn(Optional.of(retencao));
        when(retencaoRepository.findByRetencaoIdForUpdate(retencaoId))
                .thenReturn(Optional.of(retencao));
        when(cartaoRepository.findByIdForUpdate(31L)).thenReturn(Optional.of(cartao));

        assertThrows(BusinessException.class, () -> service.capturar(
                retencaoId,
                new CartaoCapturaRequest(
                        new BigDecimal("20.01"), capturaId, "c".repeat(64))));

        verify(transacaoRepository, never()).save(any(Transacao.class));
        assertEquals(new BigDecimal("30.00"), retencao.getValorCapturado());
    }

    @Test
    void expiracaoResidualDeUmCentavoLiberaSomenteNaoCapturado() {
        UUID retencaoId = UUID.fromString("13131313-1313-1313-1313-131313131313");
        CartaoPreAutorizacao retencao = retencao(retencaoId, new BigDecimal("10.00"));
        retencao.setValorCapturado(new BigDecimal("9.99"));
        retencao.setStatus(CartaoPreAutorizacao.PARCIALMENTE_CAPTURADA);
        retencao.setExpiraEm(LocalDateTime.now().minusSeconds(1));
        Cartao cartao = cartao(new BigDecimal("500.00"), new BigDecimal("10.00"));
        when(retencaoRepository
                .findByStatusInAndExpiraEmLessThanEqualOrderByExpiraEmAscIdAsc(
                        eq(STATUS_RETENCAO_ATIVA),
                        any(LocalDateTime.class),
                        eq(PageRequest.of(0, 100))))
                .thenReturn(List.of(retencao));
        when(cartaoRepository.findByIdForUpdate(31L))
                .thenReturn(Optional.of(cartao));
        when(retencaoRepository.findByRetencaoIdForUpdate(retencaoId))
                .thenReturn(Optional.of(retencao));

        assertEquals(1, service.expirarRetencoesVencidas());

        assertEquals(CartaoPreAutorizacao.EXPIRADA, retencao.getStatus());
        assertEquals(new BigDecimal("9.99"), retencao.getValorCapturado());
        assertEquals(new BigDecimal("9.99"), cartao.getSaldoDevedor());
        verify(outboxEventService).enfileirar(
                eq("CARTAO_PRE_AUTORIZACAO_EXPIRADA"),
                eq(91L),
                org.mockito.ArgumentMatchers.argThat(payload ->
                        payload.contains("\"valorLiberado\":\"0.01\"")
                                && payload.contains("\"valorCapturado\":\"9.99\"")));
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

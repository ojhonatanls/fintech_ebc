// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.cartao;

import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import br.com.ebc.core.ledger.LancamentoContabilService;
import br.com.ebc.core.ledger.LancamentoContabil;
import br.com.ebc.core.ledger.LancamentoContabilRepository;
import br.com.ebc.core.ledger.OutboxEventService;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import br.com.ebc.credit.fatura.FaturaService;
import br.com.ebc.credit.fatura.InvoiceClosingCalculatorService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FaturaCartaoServiceTest {

    @Mock private FaturaCartaoRepository faturaRepository;
    @Mock private FaturaCartaoItemRepository itemRepository;
    @Mock private CartaoRepository cartaoRepository;
    @Mock private ClienteRepository clienteRepository;
    @Mock private ContaRepository contaRepository;
    @Mock private TransacaoRepository transacaoRepository;
    @Mock private LancamentoContabilService lancamentoContabilService;
    @Mock private LancamentoContabilRepository lancamentoRepository;
    @Mock private OutboxEventService outboxEventService;

    @InjectMocks private FaturaCartaoService service;

    @Spy private FaturaService calculadora = new FaturaService();
    @Spy private InvoiceClosingCalculatorService calculadoraFechamento = new InvoiceClosingCalculatorService();

    @Test
    void fechaFaturaComComprasDoPeriodoEGuardaItens() {
        Cartao cartao = cartao();
        Transacao compra = compra(501L, "75.30");
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com")).thenReturn(List.of(titular()));
        when(cartaoRepository.findByIdAndClienteIdForUpdate(31L, 7L)).thenReturn(Optional.of(cartao));
        when(faturaRepository.findByCartaoIdAndPeriodoInicioAndPeriodoFim(31L, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30))).thenReturn(Optional.empty());
        when(faturaRepository.findByCartaoIdAndStatusInOrderByPeriodoFimDesc(31L, List.of(FaturaCartao.STATUS_ABERTA, FaturaCartao.STATUS_PARCIAL))).thenReturn(List.of());
        when(transacaoRepository.findByCartaoIdAndTipoStartingWithAndStatusAndCriadoEmGreaterThanEqualAndCriadoEmLessThan(any(), any(), any(), any(), any())).thenReturn(List.of(compra));
        when(faturaRepository.save(any())).thenAnswer(invocation -> { FaturaCartao fatura = invocation.getArgument(0); fatura.setId(91L); return fatura; });
        FaturaCartaoDetalhe detalhe = service.fecharFatura("cliente@ebc.com", 31L, new FaturaFechamentoRequest(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 10)));
        assertEquals(new BigDecimal("75.30"), detalhe.fatura().getValorTotal());
        assertEquals(1, detalhe.itens().size());
        assertEquals(501L, detalhe.itens().get(0).getTransacaoId());
        assertEquals(FaturaCartao.STATUS_ABERTA, detalhe.fatura().getStatus());
        assertEquals(new BigDecimal("30.00"), detalhe.fatura().getPagamentoMinimo());
        assertEquals(new BigDecimal("75.30"), detalhe.fatura().getSaldoRotativo());
        assertEquals(new BigDecimal("7.53"), detalhe.fatura().getJurosRotativo());
        assertEquals(new BigDecimal("82.83"), detalhe.fatura().getSaldoProximaFatura());
        verify(itemRepository).saveAll(anyList());
        verify(cartaoRepository).save(cartao);
    }

    @Test
    void consolidaTodosOsSaldosEmAbertoSemDuplicarCobrancas() {
        Cartao cartao = cartao();
        FaturaCartao faturaMaisAntiga = fatura(UUID.randomUUID(), "100.00", "50.00");
        faturaMaisAntiga.setId(89L);
        FaturaCartao faturaRecente = fatura(UUID.randomUUID(), "80.00", "20.00");
        faturaRecente.setId(90L);
        List<FaturaCartao> faturasAnteriores = List.of(faturaRecente, faturaMaisAntiga);
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com")).thenReturn(List.of(titular()));
        when(cartaoRepository.findByIdAndClienteIdForUpdate(31L, 7L)).thenReturn(Optional.of(cartao));
        when(faturaRepository.findByCartaoIdAndPeriodoInicioAndPeriodoFim(31L, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30))).thenReturn(Optional.empty());
        when(faturaRepository.findByCartaoIdAndStatusInOrderByPeriodoFimDesc(31L, List.of(FaturaCartao.STATUS_ABERTA, FaturaCartao.STATUS_PARCIAL))).thenReturn(faturasAnteriores);
        when(transacaoRepository.findByCartaoIdAndTipoStartingWithAndStatusAndCriadoEmGreaterThanEqualAndCriadoEmLessThan(any(), any(), any(), any(), any())).thenReturn(List.of(compra(503L, "25.00")));
        when(faturaRepository.save(any())).thenAnswer(invocation -> { FaturaCartao faturaSalva = invocation.getArgument(0); if (faturaSalva.getId() == null) { faturaSalva.setId(93L); } return faturaSalva; });
        FaturaCartaoDetalhe detalhe = service.fecharFatura("cliente@ebc.com", 31L, new FaturaFechamentoRequest(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 10)));
        assertEquals(new BigDecimal("135.00"), detalhe.fatura().getValorTotal());
        assertEquals(FaturaCartao.STATUS_CONSOLIDADA, faturaMaisAntiga.getStatus());
        assertEquals(FaturaCartao.STATUS_CONSOLIDADA, faturaRecente.getStatus());
        assertEquals(new BigDecimal("148.50"), cartao.getSaldoDevedor());
    }

    @Test
    void fechamentoAcumulaSaldoAnteriorComComprasDoCiclo() {
        Cartao cartao = cartao();
        cartao.setSaldoDevedor(new BigDecimal("150.00"));
        FaturaCartao anterior = fatura(UUID.randomUUID(), "100.00", "40.00");
        anterior.setPeriodoFim(LocalDate.of(2026, 10, 31));
        Transacao compra = compra(502L, "50.00");
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com")).thenReturn(List.of(titular()));
        when(cartaoRepository.findByIdAndClienteIdForUpdate(31L, 7L)).thenReturn(Optional.of(cartao));
        when(faturaRepository.findByCartaoIdAndPeriodoInicioAndPeriodoFim(31L, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30))).thenReturn(Optional.empty());
        when(faturaRepository.findByCartaoIdAndStatusInOrderByPeriodoFimDesc(31L, List.of(FaturaCartao.STATUS_ABERTA, FaturaCartao.STATUS_PARCIAL))).thenReturn(List.of(anterior));
        when(transacaoRepository.findByCartaoIdAndTipoStartingWithAndStatusAndCriadoEmGreaterThanEqualAndCriadoEmLessThan(any(), any(), any(), any(), any())).thenReturn(List.of(compra));
        when(faturaRepository.save(any())).thenAnswer(invocation -> { FaturaCartao fatura = invocation.getArgument(0); fatura.setId(92L); return fatura; });
        FaturaCartaoDetalhe detalhe = service.fecharFatura("cliente@ebc.com", 31L, new FaturaFechamentoRequest(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 10)));
        assertEquals(new BigDecimal("110.00"), detalhe.fatura().getValorTotal());
        assertEquals(new BigDecimal("30.00"), detalhe.fatura().getPagamentoMinimo());
        assertEquals(new BigDecimal("110.00"), detalhe.fatura().getSaldoRotativo());
        assertEquals(new BigDecimal("11.00"), detalhe.fatura().getJurosRotativo());
        assertEquals(new BigDecimal("121.00"), detalhe.fatura().getSaldoProximaFatura());
        assertEquals(new BigDecimal("121.00"), cartao.getSaldoDevedor());
        assertEquals(FaturaCartao.STATUS_CONSOLIDADA, anterior.getStatus());
    }

    @Test
    void fechamentoRepetidoRetornaFaturaExistenteSemDuplicarCompras() {
        FaturaCartao fatura = new FaturaCartao();
        fatura.setId(91L);
        fatura.setValorTotal(new BigDecimal("75.30"));
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com")).thenReturn(List.of(titular()));
        when(cartaoRepository.findByIdAndClienteIdForUpdate(31L, 7L)).thenReturn(Optional.of(cartao()));
        when(faturaRepository.findByCartaoIdAndPeriodoInicioAndPeriodoFim(31L, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30))).thenReturn(Optional.of(fatura));
        when(itemRepository.findByFaturaIdOrderByCompraEmAsc(91L)).thenReturn(List.of());
        FaturaCartaoDetalhe detalhe = service.fecharFatura("cliente@ebc.com", 31L, new FaturaFechamentoRequest(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 10)));
        assertEquals(91L, detalhe.fatura().getId());
        verify(transacaoRepository, never()).findByCartaoIdAndTipoStartingWithAndStatusAndCriadoEmGreaterThanEqualAndCriadoEmLessThan(any(), any(), any(), any(), any());
    }

    @Test
    void pagamentoParcialDebitaContaEAtualizaFatura() {
        UUID faturaId = UUID.randomUUID();
        FaturaCartao fatura = fatura(faturaId, "100.00", "0.00");
        Cartao cartao = cartao();
        cartao.setSaldoDevedor(new BigDecimal("100.00"));
        Conta conta = conta();
        UUID chaveIdempotencia = UUID.randomUUID();
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com")).thenReturn(List.of(titular()));
        when(faturaRepository.findByFaturaId(faturaId)).thenReturn(Optional.of(fatura));
        when(faturaRepository.findByFaturaIdForUpdate(faturaId)).thenReturn(Optional.of(fatura));
        when(cartaoRepository.findByIdAndClienteIdForUpdate(31L, 7L)).thenReturn(Optional.of(cartao));
        when(transacaoRepository.findByChaveIdempotencia(chaveIdempotencia)).thenReturn(Optional.empty());
        when(contaRepository.findByIdForUpdate(41L)).thenReturn(Optional.of(conta));
        when(transacaoRepository.save(any())).thenAnswer(invocation -> { Transacao transacao = invocation.getArgument(0); transacao.setId(991L); return transacao; });
        PagamentoFaturaResponse response = service.pagarFatura("cliente@ebc.com", faturaId, new PagamentoFaturaRequest(new BigDecimal("40.00"), chaveIdempotencia));
        assertEquals(new BigDecimal("460.00"), conta.getSaldo());
        assertEquals(new BigDecimal("60.00"), cartao.getSaldoDevedor());
        assertEquals(new BigDecimal("40.00"), fatura.getValorPago());
        assertEquals(FaturaCartao.STATUS_PARCIAL, fatura.getStatus());
        assertEquals(991L, response.transacaoId());
    }

    @Test
    void repeticaoComMesmaChaveDeIdempotenciaNaoDebitaNovamente() {
        UUID faturaId = UUID.randomUUID();
        UUID chaveIdempotencia = UUID.randomUUID();
        FaturaCartao fatura = fatura(faturaId, "100.00", "40.00");
        Transacao anterior = new Transacao();
        anterior.setId(991L);
        anterior.setFaturaId(faturaId);
        anterior.setValor(new BigDecimal("40.00"));
        anterior.setCriadoEm(LocalDateTime.now());
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com")).thenReturn(List.of(titular()));
        when(faturaRepository.findByFaturaId(faturaId)).thenReturn(Optional.of(fatura));
        when(faturaRepository.findByFaturaIdForUpdate(faturaId)).thenReturn(Optional.of(fatura));
        when(cartaoRepository.findByIdAndClienteIdForUpdate(31L, 7L)).thenReturn(Optional.of(cartao()));
        when(transacaoRepository.findByChaveIdempotencia(chaveIdempotencia)).thenReturn(Optional.of(anterior));
        PagamentoFaturaResponse response = service.pagarFatura("cliente@ebc.com", faturaId, new PagamentoFaturaRequest(new BigDecimal("40.00"), chaveIdempotencia));
        assertTrue(response.jaProcessado());
        assertEquals(991L, response.transacaoId());
        verify(contaRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void rejeitaPagamentoMaiorQueSaldoDevedor() {
        UUID faturaId = UUID.randomUUID();
        FaturaCartao fatura = fatura(faturaId, "100.00", "80.00");
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com")).thenReturn(List.of(titular()));
        when(faturaRepository.findByFaturaId(faturaId)).thenReturn(Optional.of(fatura));
        when(faturaRepository.findByFaturaIdForUpdate(faturaId)).thenReturn(Optional.of(fatura));
        when(cartaoRepository.findByIdAndClienteIdForUpdate(31L, 7L)).thenReturn(Optional.of(cartao()));
        when(transacaoRepository.findByChaveIdempotencia(any())).thenReturn(Optional.empty());
        assertThrows(BusinessException.class, () -> service.pagarFatura("cliente@ebc.com", faturaId, new PagamentoFaturaRequest(new BigDecimal("30.00"), UUID.randomUUID())));
    }

    @Test
    void naoPermitePagarNovamenteSaldoConsolidadoEmFaturaPosterior() {
        UUID faturaId = UUID.randomUUID();
        FaturaCartao fatura = fatura(faturaId, "100.00", "40.00");
        fatura.setStatus(FaturaCartao.STATUS_CONSOLIDADA);
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com")).thenReturn(List.of(titular()));
        when(faturaRepository.findByFaturaId(faturaId)).thenReturn(Optional.of(fatura));
        when(faturaRepository.findByFaturaIdForUpdate(faturaId)).thenReturn(Optional.of(fatura));
        when(cartaoRepository.findByIdAndClienteIdForUpdate(31L, 7L)).thenReturn(Optional.of(cartao()));
        when(transacaoRepository.findByChaveIdempotencia(any())).thenReturn(Optional.empty());
        assertThrows(BusinessException.class, () -> service.pagarFatura("cliente@ebc.com", faturaId, new PagamentoFaturaRequest(new BigDecimal("20.00"), UUID.randomUUID())));
        verify(contaRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void consultaHistoricoPersistidoEReconciliaPagamentoComLancamentos() {
        UUID faturaId = UUID.randomUUID();
        Transacao pagamento = pagamento(991L, faturaId, "40.00");
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com")).thenReturn(List.of(titular()));
        when(faturaRepository.findByFaturaId(faturaId)).thenReturn(Optional.of(fatura(faturaId, "100.00", "40.00")));
        when(cartaoRepository.findByIdAndClienteId(31L, 7L)).thenReturn(Optional.of(cartao()));
        when(transacaoRepository.findByFaturaIdAndTipoAndStatusOrderByCriadoEmDescIdDesc(faturaId, "PAGAMENTO_FATURA_CARTAO", "CONCLUIDA", PageRequest.of(0, 20))).thenReturn(new PageImpl<>(List.of(pagamento), PageRequest.of(0, 20), 1));
        when(transacaoRepository.somarPagamentosFatura(faturaId, "PAGAMENTO_FATURA_CARTAO", "CONCLUIDA")).thenReturn(new BigDecimal("40.00"));
        when(lancamentoRepository.findByTransacaoIdInOrderByTransacaoIdAscIdAsc(List.of(991L))).thenReturn(List.of(lancamento(991L, 41L, null, "DEBITO", "40.00"), lancamento(991L, null, "PAGAMENTOS_FATURA_CARTAO_A_RECEBER", "CREDITO", "40.00")));
        FaturaCartaoPagamentoHistorico historico = service.consultarPagamentos("cliente@ebc.com", faturaId, 0, 20);
        assertEquals(new BigDecimal("40.00"), historico.valorPagamentosPersistidos());
        assertEquals(new BigDecimal("60.00"), historico.saldoDevedor());
        assertEquals(1, historico.totalPagamentos());
        assertTrue(historico.valorPagoReconciliado());
        assertTrue(historico.pagamentos().get(0).lancamentosConciliados());
        assertEquals(991L, historico.pagamentos().get(0).transacaoId());
    }

    @Test
    void indicaDivergenciaEntreFaturaPagamentoELancamentosSemMascararHistorico() {
        UUID faturaId = UUID.randomUUID();
        Transacao pagamento = pagamento(992L, faturaId, "40.00");
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com")).thenReturn(List.of(titular()));
        when(faturaRepository.findByFaturaId(faturaId)).thenReturn(Optional.of(fatura(faturaId, "100.00", "50.00")));
        when(cartaoRepository.findByIdAndClienteId(31L, 7L)).thenReturn(Optional.of(cartao()));
        when(transacaoRepository.findByFaturaIdAndTipoAndStatusOrderByCriadoEmDescIdDesc(faturaId, "PAGAMENTO_FATURA_CARTAO", "CONCLUIDA", PageRequest.of(0, 20))).thenReturn(new PageImpl<>(List.of(pagamento), PageRequest.of(0, 20), 1));
        when(transacaoRepository.somarPagamentosFatura(faturaId, "PAGAMENTO_FATURA_CARTAO", "CONCLUIDA")).thenReturn(new BigDecimal("40.00"));
        when(lancamentoRepository.findByTransacaoIdInOrderByTransacaoIdAscIdAsc(List.of(992L))).thenReturn(List.of(lancamento(992L, 41L, null, "DEBITO", "39.00")));
        FaturaCartaoPagamentoHistorico historico = service.consultarPagamentos("cliente@ebc.com", faturaId, 0, 20);
        assertFalse(historico.valorPagoReconciliado());
        assertFalse(historico.pagamentos().get(0).lancamentosConciliados());
        assertEquals(1, historico.pagamentos().size());
    }

    @Test
    void impedeHistoricoDeFaturaDeOutroTitularEParametrosDePaginacaoInvalidos() {
        UUID faturaId = UUID.randomUUID();
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com")).thenReturn(List.of(titular()));
        when(faturaRepository.findByFaturaId(faturaId)).thenReturn(Optional.of(fatura(faturaId, "100.00", "0.00")));
        when(cartaoRepository.findByIdAndClienteId(31L, 7L)).thenReturn(Optional.empty());
        assertThrows(BusinessException.class, () -> service.consultarPagamentos("cliente@ebc.com", faturaId, 0, 20));
        assertThrows(BusinessException.class, () -> service.consultarPagamentos("cliente@ebc.com", faturaId, 0, 101));
        verify(transacaoRepository, never()).findByFaturaIdAndTipoAndStatusOrderByCriadoEmDescIdDesc(any(), any(), any(), any());
    }

    @Test
    void pagamentoDeUmCentavoQuitaFaturaEZeraSaldos() {
        UUID faturaId = UUID.randomUUID();
        FaturaCartao fatura = fatura(faturaId, "50.00", "49.99");
        Cartao cartao = cartao();
        cartao.setSaldoDevedor(new BigDecimal("0.01"));
        Conta conta = conta();
        conta.setSaldo(new BigDecimal("10.00"));
        UUID chaveIdempotencia = UUID.randomUUID();
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com")).thenReturn(List.of(titular()));
        when(faturaRepository.findByFaturaId(faturaId)).thenReturn(Optional.of(fatura));
        when(faturaRepository.findByFaturaIdForUpdate(faturaId)).thenReturn(Optional.of(fatura));
        when(cartaoRepository.findByIdAndClienteIdForUpdate(31L, 7L)).thenReturn(Optional.of(cartao));
        when(transacaoRepository.findByChaveIdempotencia(chaveIdempotencia)).thenReturn(Optional.empty());
        when(contaRepository.findByIdForUpdate(41L)).thenReturn(Optional.of(conta));
        when(transacaoRepository.save(any())).thenAnswer(invocation -> { Transacao transacao = invocation.getArgument(0); transacao.setId(993L); return transacao; });
        PagamentoFaturaResponse response = service.pagarFatura("cliente@ebc.com", faturaId, new PagamentoFaturaRequest(new BigDecimal("0.01"), chaveIdempotencia));
        assertEquals(new BigDecimal("9.99"), conta.getSaldo());
        assertEquals(new BigDecimal("0.00"), cartao.getSaldoDevedor());
        assertEquals(new BigDecimal("50.00"), fatura.getValorPago());
        assertEquals(FaturaCartao.STATUS_PAGA, fatura.getStatus());
        assertEquals(new BigDecimal("0.00"), response.saldoDevedor());
        assertEquals(993L, response.transacaoId());
        assertFalse(response.jaProcessado());
        verify(lancamentoContabilService).registrarMovimentoExterno(any(Transacao.class), any(Conta.class), eq(new BigDecimal("0.01")), eq("DEBITO"), eq("PAGAMENTOS_FATURA_CARTAO_A_RECEBER"));
        verify(outboxEventService).enfileirarTransacao(eq("FATURA_CARTAO_PAGA"), any(Transacao.class));
        verify(faturaRepository).save(fatura);
        verify(cartaoRepository).save(cartao);
        verify(contaRepository).save(conta);
    }

    @Test
    void pagamentoTotalDoSaldoRestanteMarcaFaturaPaga() {
        UUID faturaId = UUID.randomUUID();
        FaturaCartao fatura = fatura(faturaId, "100.00", "40.00");
        Cartao cartao = cartao();
        cartao.setSaldoDevedor(new BigDecimal("60.00"));
        Conta conta = conta();
        UUID chaveIdempotencia = UUID.randomUUID();
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com")).thenReturn(List.of(titular()));
        when(faturaRepository.findByFaturaId(faturaId)).thenReturn(Optional.of(fatura));
        when(faturaRepository.findByFaturaIdForUpdate(faturaId)).thenReturn(Optional.of(fatura));
        when(cartaoRepository.findByIdAndClienteIdForUpdate(31L, 7L)).thenReturn(Optional.of(cartao));
        when(transacaoRepository.findByChaveIdempotencia(chaveIdempotencia)).thenReturn(Optional.empty());
        when(contaRepository.findByIdForUpdate(41L)).thenReturn(Optional.of(conta));
        when(transacaoRepository.save(any())).thenAnswer(invocation -> { Transacao transacao = invocation.getArgument(0); transacao.setId(994L); return transacao; });
        PagamentoFaturaResponse response = service.pagarFatura("cliente@ebc.com", faturaId, new PagamentoFaturaRequest(new BigDecimal("60.00"), chaveIdempotencia));
        assertEquals(new BigDecimal("440.00"), conta.getSaldo());
        assertEquals(new BigDecimal("0.00"), cartao.getSaldoDevedor());
        assertEquals(new BigDecimal("100.00"), fatura.getValorPago());
        assertEquals(FaturaCartao.STATUS_PAGA, fatura.getStatus());
        assertEquals(FaturaCartao.STATUS_PAGA, response.status());
        assertEquals(new BigDecimal("0.00"), response.saldoDevedor());
        verify(outboxEventService).enfileirarTransacao(eq("FATURA_CARTAO_PAGA"), any(Transacao.class));
    }

    @Test
    void rejeitaChaveIdempotenciaComValorDivergente() {
        UUID faturaId = UUID.randomUUID();
        UUID chaveIdempotencia = UUID.randomUUID();
        FaturaCartao fatura = fatura(faturaId, "100.00", "40.00");
        Transacao anterior = new Transacao();
        anterior.setId(991L);
        anterior.setFaturaId(faturaId);
        anterior.setValor(new BigDecimal("40.00"));
        anterior.setCriadoEm(LocalDateTime.now());
        when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com")).thenReturn(List.of(titular()));
        when(faturaRepository.findByFaturaId(faturaId)).thenReturn(Optional.of(fatura));
        when(faturaRepository.findByFaturaIdForUpdate(faturaId)).thenReturn(Optional.of(fatura));
        when(cartaoRepository.findByIdAndClienteIdForUpdate(31L, 7L)).thenReturn(Optional.of(cartao()));
        when(transacaoRepository.findByChaveIdempotencia(chaveIdempotencia)).thenReturn(Optional.of(anterior));
        assertThrows(BusinessException.class, () -> service.pagarFatura("cliente@ebc.com", faturaId, new PagamentoFaturaRequest(new BigDecimal("0.01"), chaveIdempotencia)));
        verify(contaRepository, never()).findByIdForUpdate(any());
        verify(transacaoRepository, never()).save(any());
    }

    private Cliente titular() {
        Cliente titular = new Cliente();
        titular.setId(7L);
        titular.setEmail("cliente@ebc.com");
        return titular;
    }

    private Cartao cartao() {
        Cartao cartao = new Cartao();
        cartao.setId(31L);
        cartao.setClienteId(7L);
        cartao.setContaId(41L);
        cartao.setNumero("4000000000001234");
        cartao.setTipo("CREDITO");
        cartao.setSaldoDevedor(new BigDecimal("100.00"));
        return cartao;
    }

    private Conta conta() {
        Conta conta = new Conta();
        conta.setId(41L);
        conta.setClienteId(7L);
        conta.setStatus("ATIVA");
        conta.setSaldo(new BigDecimal("500.00"));
        return conta;
    }

    private Transacao compra(Long id, String valor) {
        Transacao transacao = new Transacao();
        transacao.setId(id);
        transacao.setCartaoId(31L);
        transacao.setValor(new BigDecimal(valor));
        transacao.setDescricao("Mercado");
        transacao.setCriadoEm(LocalDateTime.of(2026, 11, 15, 12, 0));
        return transacao;
    }

    private Transacao pagamento(Long id, UUID faturaId, String valor) {
        Transacao transacao = new Transacao();
        transacao.setId(id);
        transacao.setContaOrigemId(41L);
        transacao.setFaturaId(faturaId);
        transacao.setValor(new BigDecimal(valor));
        transacao.setTipo("PAGAMENTO_FATURA_CARTAO");
        transacao.setStatus("CONCLUIDA");
        transacao.setCriadoEm(LocalDateTime.of(2026, 12, 1, 10, 0));
        return transacao;
    }

    private LancamentoContabil lancamento(Long transacaoId, Long contaId, String contaContabil, String lado, String valor) {
        LancamentoContabil lancamento = new LancamentoContabil();
        lancamento.setTransacaoId(transacaoId);
        lancamento.setContaId(contaId);
        lancamento.setContaContabil(contaContabil);
        lancamento.setLado(lado);
        lancamento.setValor(new BigDecimal(valor));
        return lancamento;
    }

    private FaturaCartao fatura(UUID faturaId, String total, String pago) {
        FaturaCartao fatura = new FaturaCartao();
        fatura.setId(91L);
        fatura.setFaturaId(faturaId);
        fatura.setCartaoId(31L);
        fatura.setValorTotal(new BigDecimal(total));
        fatura.setValorPago(new BigDecimal(pago));
        fatura.setStatus(FaturaCartao.STATUS_ABERTA);
        return fatura;
    }
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.pix;

import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import br.com.ebc.core.ledger.LancamentoContabil;
import br.com.ebc.core.ledger.LancamentoContabilRepository;
import br.com.ebc.core.ledger.LancamentoContabilService;
import br.com.ebc.core.ledger.OutboxEventService;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import br.com.ebc.pix.engine.PixMedRefundProcessor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PixDevolucaoServiceTest {

    private static final Long CLIENTE_ID = 7L;
    private static final Long TRANSACAO_ORIGINAL_ID = 100L;
    private static final Long CONTA_PAGADORA_ORIGINAL_ID = 10L;
    private static final Long CONTA_RECEBEDORA_ORIGINAL_ID = 20L;
    private static final String ORIGINAL_END_TO_END_ID = "E2E-PIX-001";
    private static final String REFUND_ID = "MED-PIX-001";
    private static final UUID CHAVE_IDEMPOTENCIA =
            UUID.fromString("7848d208-1e1e-4e8d-a47c-d49642d1f099");
    private static final BigDecimal VALOR_DEVOLUCAO = new BigDecimal("30.00");
    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-12-12T10:00:00Z"),
            ZoneId.of("America/Sao_Paulo"));

    @Mock
    private ClienteRepository clienteRepository;

    @Mock
    private ContaRepository contaRepository;

    @Mock
    private TransacaoRepository transacaoRepository;

    @Mock
    private PixDevolucaoRepository devolucaoRepository;

    @Mock
    private PixDevolucaoIdempotenciaService idempotenciaService;

    @Mock
    private LancamentoContabilService lancamentoContabilService;

    @Mock
    private LancamentoContabilRepository lancamentoRepository;

    @Mock
    private OutboxEventService outboxEventService;

    private PixDevolucaoService service;
    private Cliente titular;
    private Transacao original;
    private Conta contaPagadoraOriginal;
    private Conta contaRecebedoraOriginal;

    @BeforeEach
    void setUp() {
        service = new PixDevolucaoService(
                clienteRepository,
                contaRepository,
                transacaoRepository,
                devolucaoRepository,
                idempotenciaService,
                lancamentoContabilService,
                lancamentoRepository,
                outboxEventService,
                new PixMedRefundProcessor(),
                new ObjectMapper(),
                CLOCK);
        titular = cliente(CLIENTE_ID);
        original = transacaoOriginal();
        contaPagadoraOriginal = conta(
                CONTA_PAGADORA_ORIGINAL_ID,
                9L,
                new BigDecimal("5.00"));
        contaRecebedoraOriginal = conta(
                CONTA_RECEBEDORA_ORIGINAL_ID,
                CLIENTE_ID,
                new BigDecimal("50.00"));
    }

    @Test
    void devolveValorParcialComLancamentosBalanceadosEEventoDeOutbox() throws Exception {
        prepararSolicitacaoValida(BigDecimal.ZERO, VALOR_DEVOLUCAO, true);

        PixDevolucaoResponse resposta = service.devolver(
                "titular@ebc.com",
                request(VALOR_DEVOLUCAO),
                CHAVE_IDEMPOTENCIA);

        assertEquals(TRANSACAO_ORIGINAL_ID, resposta.transacaoOriginalId());
        assertEquals(301L, resposta.transacaoDevolucaoId());
        assertEquals(VALOR_DEVOLUCAO, resposta.valor());
        assertEquals(PixMedRefundProcessor.RefundStatus.COMPLETED, resposta.status());
        assertEquals(new BigDecimal("20.00"), contaRecebedoraOriginal.getSaldo());
        assertEquals(new BigDecimal("35.00"), contaPagadoraOriginal.getSaldo());

        ArgumentCaptor<Transacao> transacaoCaptor =
                ArgumentCaptor.forClass(Transacao.class);
        verify(transacaoRepository).save(transacaoCaptor.capture());
        Transacao transacaoDevolucao = transacaoCaptor.getValue();
        assertEquals("PIX_DEVOLUCAO", transacaoDevolucao.getTipo());
        assertEquals(CONTA_RECEBEDORA_ORIGINAL_ID, transacaoDevolucao.getContaOrigemId());
        assertEquals(CONTA_PAGADORA_ORIGINAL_ID, transacaoDevolucao.getContaDestinoId());
        assertEquals(VALOR_DEVOLUCAO, transacaoDevolucao.getValor());
        verify(lancamentoContabilService).registrarTransferencia(
                transacaoDevolucao,
                contaRecebedoraOriginal,
                contaPagadoraOriginal,
                VALOR_DEVOLUCAO);

        ArgumentCaptor<String> eventoCaptor = ArgumentCaptor.forClass(String.class);
        verify(outboxEventService).enfileirar(
                eq("PIX_MED_REFUND_STATUS_V1"),
                eq(301L),
                eventoCaptor.capture());
        JsonNode evento = new ObjectMapper().readTree(eventoCaptor.getValue());
        assertEquals("PIX_MED_REFUND_STATUS_V1", evento.path("eventType").asText());
        assertEquals(REFUND_ID, evento.path("payload").path("refundId").asText());
        assertEquals(
                ORIGINAL_END_TO_END_ID,
                evento.path("payload").path("transactionId").asText());
        assertEquals("COMPLETED", evento.path("payload").path("status").asText());
        assertTrue(evento.path("sourceDigest").asText().matches("[0-9a-f]{64}"));
        verify(devolucaoRepository).save(any(PixDevolucao.class));
    }

    @Test
    void devolucaoParcialPodeConsumirExatamenteOSaldoRestante() {
        prepararSolicitacaoValida(
                new BigDecimal("70.00"),
                VALOR_DEVOLUCAO,
                true);

        PixDevolucaoResponse resposta = service.devolver(
                "titular@ebc.com",
                request(VALOR_DEVOLUCAO),
                CHAVE_IDEMPOTENCIA);

        assertEquals(new BigDecimal("20.00"), contaRecebedoraOriginal.getSaldo());
        assertEquals(new BigDecimal("35.00"), contaPagadoraOriginal.getSaldo());
        assertEquals(301L, resposta.transacaoDevolucaoId());
    }

    @Test
    void rejeitaValorAcimaDoSaldoDevolvivelSemAlterarContas() {
        prepararSolicitacaoAntesDoBloqueio(
                new BigDecimal("70.00"),
                new BigDecimal("30.01"),
                true);

        assertThrows(BusinessException.class, () -> service.devolver(
                "titular@ebc.com",
                request(new BigDecimal("30.01")),
                CHAVE_IDEMPOTENCIA));

        assertEquals(new BigDecimal("50.00"), contaRecebedoraOriginal.getSaldo());
        assertEquals(new BigDecimal("5.00"), contaPagadoraOriginal.getSaldo());
        verify(contaRepository, never()).findByIdForUpdate(any());
        verify(transacaoRepository, never()).save(any(Transacao.class));
        verifyNoInteractions(lancamentoContabilService, outboxEventService);
    }

    @Test
    void somenteORecebedorOriginalPodeSolicitarDevolucao() {
        prepararIdentidade(new BigDecimal("100.00"), 9L);

        assertThrows(BusinessException.class, () -> service.devolver(
                "titular@ebc.com",
                request(VALOR_DEVOLUCAO),
                CHAVE_IDEMPOTENCIA));

        verifyNoInteractions(idempotenciaService, lancamentoContabilService, outboxEventService);
        verify(contaRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void rejeitaDevolucaoQuandoSaldoDoRecebedorOriginalEInsuficiente() {
        contaRecebedoraOriginal.setSaldo(new BigDecimal("20.00"));
        prepararSolicitacaoAntesDoBloqueio(
                BigDecimal.ZERO,
                VALOR_DEVOLUCAO,
                true);
        prepararBloqueioDeContas();

        assertThrows(BusinessException.class, () -> service.devolver(
                "titular@ebc.com",
                request(VALOR_DEVOLUCAO),
                CHAVE_IDEMPOTENCIA));

        assertEquals(new BigDecimal("20.00"), contaRecebedoraOriginal.getSaldo());
        assertEquals(new BigDecimal("5.00"), contaPagadoraOriginal.getSaldo());
        verify(transacaoRepository, never()).save(any(Transacao.class));
        verifyNoInteractions(lancamentoContabilService, outboxEventService);
    }

    @Test
    void repeticaoIdempotenteRetornaDevolucaoPersistidaSemNovoLancamento() {
        prepararIdentidade(new BigDecimal("100.00"), CLIENTE_ID);
        PixDevolucao existente = devolucao(
                VALOR_DEVOLUCAO,
                PixDevolucao.CONCLUIDA,
                301L,
                "fingerprint");
        when(idempotenciaService.reservar(
                eq(CHAVE_IDEMPOTENCIA),
                eq(REFUND_ID),
                eq(TRANSACAO_ORIGINAL_ID),
                eq(CLIENTE_ID),
                eq(VALOR_DEVOLUCAO),
                eq("FRAUD"),
                anyString()))
                .thenAnswer(invocation -> {
                    existente.setFingerprint(invocation.getArgument(6));
                    return new PixDevolucaoIdempotenciaService.Reservation(
                            existente,
                            false);
                });

        PixDevolucaoResponse resposta = service.devolver(
                "titular@ebc.com",
                request(VALOR_DEVOLUCAO),
                CHAVE_IDEMPOTENCIA);

        assertEquals(301L, resposta.transacaoDevolucaoId());
        assertEquals(PixMedRefundProcessor.RefundStatus.COMPLETED, resposta.status());
        verify(contaRepository, never()).findByIdForUpdate(any());
        verify(transacaoRepository, never()).save(any(Transacao.class));
        verifyNoInteractions(lancamentoContabilService, outboxEventService);
    }

    @Test
    void validaCamposFinanceirosAntesDeConsultarEstadoPersistido() {
        assertThrows(BusinessException.class, () -> service.devolver(
                "titular@ebc.com",
                request(new BigDecimal("10.001")),
                CHAVE_IDEMPOTENCIA));
        assertThrows(BusinessException.class, () -> service.devolver(
                "titular@ebc.com",
                request(BigDecimal.ZERO),
                CHAVE_IDEMPOTENCIA));

        verifyNoInteractions(
                clienteRepository,
                contaRepository,
                transacaoRepository,
                devolucaoRepository,
                idempotenciaService);
    }

    @Test
    void naoDevolveTransacaoOriginalQueNaoSejaPixConcluido() {
        when(clienteRepository.findByEmailIgnoreCase("titular@ebc.com"))
                .thenReturn(List.of(titular));
        when(transacaoRepository.buscarPixConcluidoParaDevolucao(
                ORIGINAL_END_TO_END_ID))
                .thenReturn(Optional.empty());

        assertThrows(BusinessException.class, () -> service.devolver(
                "titular@ebc.com",
                request(VALOR_DEVOLUCAO),
                CHAVE_IDEMPOTENCIA));

        verifyNoInteractions(idempotenciaService, lancamentoContabilService, outboxEventService);
    }

    @Test
    void consultaDevolucoesDoTitularEReconciliaSaldoELancamentos() {
        PixDevolucao concluida = devolucao(
                501L,
                "MED-PIX-101",
                new BigDecimal("30.00"),
                PixDevolucao.CONCLUIDA,
                301L);
        PixDevolucao processando = devolucao(
                502L,
                "MED-PIX-102",
                new BigDecimal("10.00"),
                PixDevolucao.PROCESSANDO,
                null);
        Transacao transacaoDevolucao = transacaoDevolucao(
                301L,
                "30.00",
                CONTA_RECEBEDORA_ORIGINAL_ID,
                CONTA_PAGADORA_ORIGINAL_ID);
        prepararConsultaHistorico(
                List.of(processando, concluida),
                List.of(transacaoDevolucao),
                List.of(
                        lancamento(301L, CONTA_RECEBEDORA_ORIGINAL_ID, "DEBITO", "30.00"),
                        lancamento(301L, CONTA_PAGADORA_ORIGINAL_ID, "CREDITO", "30.00")),
                new BigDecimal("30.00"));

        PixDevolucaoHistorico historico = service.consultarHistorico(
                "titular@ebc.com",
                ORIGINAL_END_TO_END_ID,
                0,
                20);

        assertEquals(new BigDecimal("100.00"), historico.valorOriginal());
        assertEquals(new BigDecimal("30.00"), historico.valorDevolvido());
        assertEquals(new BigDecimal("70.00"), historico.saldoDevolvivel());
        assertFalse(historico.excedeValorOriginal());
        assertEquals(2, historico.totalSolicitacoes());
        assertNull(historico.devolucoes().get(0).lancamentosConciliados());
        assertTrue(historico.devolucoes().get(1).lancamentosConciliados());
        assertEquals("MED-PIX-102", historico.devolucoes().get(0).refundId());
    }

    @Test
    void evidenciaLancamentosQueNaoCorrespondemAoValorDaDevolucao() {
        PixDevolucao concluida = devolucao(
                503L,
                "MED-PIX-103",
                new BigDecimal("30.00"),
                PixDevolucao.CONCLUIDA,
                303L);
        Transacao transacaoDevolucao = transacaoDevolucao(
                303L,
                "30.00",
                CONTA_RECEBEDORA_ORIGINAL_ID,
                CONTA_PAGADORA_ORIGINAL_ID);
        prepararConsultaHistorico(
                List.of(concluida),
                List.of(transacaoDevolucao),
                List.of(
                        lancamento(303L, CONTA_RECEBEDORA_ORIGINAL_ID, "DEBITO", "29.99"),
                        lancamento(303L, CONTA_PAGADORA_ORIGINAL_ID, "CREDITO", "30.00")),
                new BigDecimal("30.00"));

        PixDevolucaoHistorico historico = service.consultarHistorico(
                "titular@ebc.com",
                ORIGINAL_END_TO_END_ID,
                0,
                20);

        assertFalse(historico.devolucoes().get(0).lancamentosConciliados());
        assertEquals(new BigDecimal("70.00"), historico.saldoDevolvivel());
    }

    @Test
    void conservaUmCentavoNaDevolucaoEEmSeusLancamentosDePartidaDobrada() {
        PixDevolucao concluida = devolucao(
                504L,
                "MED-PIX-104",
                new BigDecimal("0.01"),
                PixDevolucao.CONCLUIDA,
                304L);
        Transacao transacaoDevolucao = transacaoDevolucao(
                304L,
                "0.01",
                CONTA_RECEBEDORA_ORIGINAL_ID,
                CONTA_PAGADORA_ORIGINAL_ID);
        prepararConsultaHistorico(
                List.of(concluida),
                List.of(transacaoDevolucao),
                List.of(
                        lancamento(304L, CONTA_RECEBEDORA_ORIGINAL_ID, "DEBITO", "0.01"),
                        lancamento(304L, CONTA_PAGADORA_ORIGINAL_ID, "CREDITO", "0.01")),
                new BigDecimal("0.01"));

        PixDevolucaoHistorico historico = service.consultarHistorico(
                "titular@ebc.com",
                ORIGINAL_END_TO_END_ID,
                0,
                20);

        assertEquals(new BigDecimal("100.00"), historico.valorOriginal());
        assertEquals(new BigDecimal("0.01"), historico.valorDevolvido());
        assertEquals(new BigDecimal("99.99"), historico.saldoDevolvivel());
        assertTrue(historico.devolucoes().get(0).lancamentosConciliados());
        assertEquals("MED-PIX-104", historico.devolucoes().get(0).refundId());
    }

    @Test
    void informaExcessoPersistidoSemTransformarSaldoNegativoEmZero() {
        prepararConsultaHistorico(
                List.of(),
                List.of(),
                List.of(),
                new BigDecimal("110.00"));

        PixDevolucaoHistorico historico = service.consultarHistorico(
                "titular@ebc.com",
                ORIGINAL_END_TO_END_ID,
                0,
                20);

        assertTrue(historico.excedeValorOriginal());
        assertEquals(new BigDecimal("-10.00"), historico.saldoDevolvivel());
    }

    @Test
    void mantemTotaisEConciliacaoEmHistoricoComMilDevolucoes() {
        List<PixDevolucao> primeiraPagina = IntStream.range(0, 100)
                .mapToObj(index -> devolucao(
                        1_000L + index,
                        "MED-PIX-" + index,
                        new BigDecimal("1.00"),
                        PixDevolucao.CONCLUIDA,
                        2_000L + index))
                .toList();
        List<Transacao> transacoes = IntStream.range(0, 100)
                .mapToObj(index -> transacaoDevolucao(
                        2_000L + index,
                        "1.00",
                        CONTA_RECEBEDORA_ORIGINAL_ID,
                        CONTA_PAGADORA_ORIGINAL_ID))
                .toList();
        List<LancamentoContabil> lancamentos = IntStream.range(0, 100)
                .boxed()
                .flatMap(index -> java.util.stream.Stream.of(
                        lancamento(
                                2_000L + index,
                                CONTA_RECEBEDORA_ORIGINAL_ID,
                                "DEBITO",
                                "1.00"),
                        lancamento(
                                2_000L + index,
                                CONTA_PAGADORA_ORIGINAL_ID,
                                "CREDITO",
                                "1.00")))
                .toList();
        prepararConsultaHistorico(
                primeiraPagina,
                transacoes,
                lancamentos,
                new BigDecimal("1000.00"),
                0,
                100,
                1000);
        original.setValor(new BigDecimal("1000.00"));

        PixDevolucaoHistorico historico = service.consultarHistorico(
                "titular@ebc.com",
                ORIGINAL_END_TO_END_ID,
                0,
                100);

        assertEquals(1000, historico.totalSolicitacoes());
        assertEquals(100, historico.devolucoes().size());
        assertEquals(new BigDecimal("1000.00"), historico.valorDevolvido());
        assertEquals(new BigDecimal("0.00"), historico.saldoDevolvivel());
        assertFalse(historico.excedeValorOriginal());
        assertTrue(historico.devolucoes().stream()
                .allMatch(PixDevolucaoHistorico.Devolucao::lancamentosConciliados));
    }

    @Test
    void negaConsultaDeOutroTitularAntesDeLerAsDevolucoes() {
        prepararIdentidadeParaHistorico(9L);

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> service.consultarHistorico(
                        "titular@ebc.com",
                        ORIGINAL_END_TO_END_ID,
                        0,
                        20));

        assertEquals(
                "A transação PIX original não foi encontrada ou não está concluída.",
                exception.getMessage());
        verifyNoInteractions(devolucaoRepository, lancamentoRepository);
    }

    @Test
    void rejeitaPaginacaoInvalidaAntesDeConsultarTitular() {
        assertThrows(BusinessException.class, () -> service.consultarHistorico(
                "titular@ebc.com",
                ORIGINAL_END_TO_END_ID,
                -1,
                20));
        assertThrows(BusinessException.class, () -> service.consultarHistorico(
                "titular@ebc.com",
                ORIGINAL_END_TO_END_ID,
                0,
                101));
        verifyNoInteractions(clienteRepository, transacaoRepository);
    }

    private void prepararConsultaHistorico(
            List<PixDevolucao> devolucoes,
            List<Transacao> transacoes,
            List<LancamentoContabil> lancamentos,
            BigDecimal valorDevolvido) {
        prepararConsultaHistorico(
                devolucoes,
                transacoes,
                lancamentos,
                valorDevolvido,
                0,
                20,
                devolucoes.size());
    }

    private void prepararConsultaHistorico(
            List<PixDevolucao> devolucoes,
            List<Transacao> transacoes,
            List<LancamentoContabil> lancamentos,
            BigDecimal valorDevolvido,
            int pagina,
            int tamanhoPagina,
            long totalSolicitacoes) {
        prepararIdentidadeParaHistorico(CLIENTE_ID);
        when(devolucaoRepository
                .findByTransacaoOriginalIdAndClienteIdOrderByCriadoEmDescIdDesc(
                        TRANSACAO_ORIGINAL_ID,
                        CLIENTE_ID,
                        PageRequest.of(pagina, tamanhoPagina)))
                .thenReturn(new PageImpl<>(
                        devolucoes,
                        PageRequest.of(pagina, tamanhoPagina),
                        totalSolicitacoes));
        when(devolucaoRepository.totalConcluidoPorTransacaoOriginalECliente(
                TRANSACAO_ORIGINAL_ID,
                CLIENTE_ID))
                .thenReturn(valorDevolvido);
        if (!transacoes.isEmpty()) {
            when(transacaoRepository.findByIdIn(any()))
                    .thenReturn(transacoes);
        }
        if (!lancamentos.isEmpty()) {
            when(lancamentoRepository
                    .findByTransacaoIdInOrderByTransacaoIdAscIdAsc(any()))
                    .thenReturn(lancamentos);
        }
    }

    private void prepararIdentidadeParaHistorico(Long clienteRecebedor) {
        original.setValor(new BigDecimal("100.00"));
        contaRecebedoraOriginal.setClienteId(clienteRecebedor);
        when(clienteRepository.findByEmailIgnoreCase("titular@ebc.com"))
                .thenReturn(List.of(titular));
        when(transacaoRepository.findByNossoNumeroAndTipoAndStatus(
                ORIGINAL_END_TO_END_ID,
                "PIX",
                "CONCLUIDA"))
                .thenReturn(Optional.of(original));
        when(contaRepository.findById(CONTA_RECEBEDORA_ORIGINAL_ID))
                .thenReturn(Optional.of(contaRecebedoraOriginal));
    }

    private void prepararSolicitacaoValida(
            BigDecimal jaDevolvido,
            BigDecimal valor,
            boolean criarReserva) {
        prepararSolicitacaoAntesDoBloqueio(
                jaDevolvido,
                valor,
                criarReserva);
        prepararBloqueioDeContas();
        prepararPersistencia();
    }

    private void prepararSolicitacaoAntesDoBloqueio(
            BigDecimal jaDevolvido,
            BigDecimal valor,
            boolean criarReserva) {
        prepararIdentidade(new BigDecimal("100.00"), CLIENTE_ID);
        when(devolucaoRepository.totalConcluidoPorTransacaoOriginal(
                TRANSACAO_ORIGINAL_ID))
                .thenReturn(jaDevolvido);
        PixDevolucao reserva = devolucao(
                valor,
                PixDevolucao.PROCESSANDO,
                null,
                null);
        when(idempotenciaService.reservar(
                eq(CHAVE_IDEMPOTENCIA),
                eq(REFUND_ID),
                eq(TRANSACAO_ORIGINAL_ID),
                eq(CLIENTE_ID),
                any(BigDecimal.class),
                eq("FRAUD"),
                anyString()))
                .thenAnswer(invocation -> {
                    reserva.setFingerprint(invocation.getArgument(6));
                    reserva.setValor(invocation.getArgument(4));
                    return new PixDevolucaoIdempotenciaService.Reservation(
                            reserva,
                            criarReserva);
                });
    }

    private void prepararBloqueioDeContas() {
        when(contaRepository.findByIdForUpdate(CONTA_PAGADORA_ORIGINAL_ID))
                .thenReturn(Optional.of(contaPagadoraOriginal));
        when(contaRepository.findByIdForUpdate(CONTA_RECEBEDORA_ORIGINAL_ID))
                .thenReturn(Optional.of(contaRecebedoraOriginal));
    }

    private void prepararPersistencia() {
        when(transacaoRepository.save(any(Transacao.class)))
                .thenAnswer(invocation -> {
                    Transacao salva = invocation.getArgument(0);
                    salva.setId(301L);
                    return salva;
                });
        when(devolucaoRepository.save(any(PixDevolucao.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    private void prepararIdentidade(BigDecimal valorOriginal, Long clienteRecebedor) {
        original.setValor(valorOriginal);
        contaRecebedoraOriginal.setClienteId(clienteRecebedor);
        when(clienteRepository.findByEmailIgnoreCase("titular@ebc.com"))
                .thenReturn(List.of(titular));
        when(transacaoRepository.buscarPixConcluidoParaDevolucao(
                ORIGINAL_END_TO_END_ID))
                .thenReturn(Optional.of(original));
        when(contaRepository.findById(CONTA_RECEBEDORA_ORIGINAL_ID))
                .thenReturn(Optional.of(contaRecebedoraOriginal));
    }

    private PixDevolucaoRequest request(BigDecimal valor) {
        return new PixDevolucaoRequest(
                ORIGINAL_END_TO_END_ID,
                REFUND_ID,
                valor,
                PixMedRefundProcessor.RefundReason.FRAUD);
    }

    private Cliente cliente(Long id) {
        Cliente cliente = new Cliente();
        cliente.setId(id);
        cliente.setEmail("titular@ebc.com");
        return cliente;
    }

    private Transacao transacaoOriginal() {
        Transacao transacao = new Transacao();
        transacao.setId(TRANSACAO_ORIGINAL_ID);
        transacao.setContaOrigemId(CONTA_PAGADORA_ORIGINAL_ID);
        transacao.setContaDestinoId(CONTA_RECEBEDORA_ORIGINAL_ID);
        transacao.setValor(new BigDecimal("100.00"));
        transacao.setTipo("PIX");
        transacao.setStatus("CONCLUIDA");
        transacao.setNossoNumero(ORIGINAL_END_TO_END_ID);
        transacao.setCriadoEm(LocalDateTime.of(2026, 12, 12, 7, 0));
        return transacao;
    }

    private Conta conta(Long id, Long clienteId, BigDecimal saldo) {
        Conta conta = new Conta();
        conta.setId(id);
        conta.setClienteId(clienteId);
        conta.setNumero(id.toString());
        conta.setSaldo(saldo);
        conta.setStatus("ATIVA");
        return conta;
    }

    private PixDevolucao devolucao(
            BigDecimal valor,
            String status,
            Long transacaoDevolucaoId,
            String fingerprint) {
        PixDevolucao devolucao = new PixDevolucao();
        devolucao.setId(501L);
        devolucao.setRefundId(REFUND_ID);
        devolucao.setTransacaoOriginalId(TRANSACAO_ORIGINAL_ID);
        devolucao.setTransacaoDevolucaoId(transacaoDevolucaoId);
        devolucao.setClienteId(CLIENTE_ID);
        devolucao.setChaveIdempotencia(CHAVE_IDEMPOTENCIA);
        devolucao.setFingerprint(fingerprint);
        devolucao.setValor(valor);
        devolucao.setMotivo("FRAUD");
        devolucao.setStatus(status);
        devolucao.setCriadoEm(LocalDateTime.of(2026, 12, 12, 7, 5));
        return devolucao;
    }

    private PixDevolucao devolucao(
            Long id,
            String refundId,
            BigDecimal valor,
            String status,
            Long transacaoDevolucaoId) {
        PixDevolucao devolucao = devolucao(
                valor,
                status,
                transacaoDevolucaoId,
                "digest");
        devolucao.setId(id);
        devolucao.setRefundId(refundId);
        return devolucao;
    }

    private Transacao transacaoDevolucao(
            Long id,
            String valor,
            Long contaOrigemId,
            Long contaDestinoId) {
        Transacao transacao = new Transacao();
        transacao.setId(id);
        transacao.setContaOrigemId(contaOrigemId);
        transacao.setContaDestinoId(contaDestinoId);
        transacao.setValor(new BigDecimal(valor));
        transacao.setTipo("PIX_DEVOLUCAO");
        transacao.setStatus("CONCLUIDA");
        return transacao;
    }

    private LancamentoContabil lancamento(
            Long transacaoId,
            Long contaId,
            String lado,
            String valor) {
        LancamentoContabil lancamento = new LancamentoContabil();
        lancamento.setTransacaoId(transacaoId);
        lancamento.setContaId(contaId);
        lancamento.setLado(lado);
        lancamento.setValor(new BigDecimal(valor));
        return lancamento;
    }
}

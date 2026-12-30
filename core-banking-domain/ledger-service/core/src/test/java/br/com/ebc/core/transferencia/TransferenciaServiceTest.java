// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.transferencia;

import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.common.logging.AuditLogger;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import br.com.ebc.core.ledger.LancamentoContabilService;
import br.com.ebc.core.ledger.LedgerSettlementEventPublisher;
import br.com.ebc.core.ledger.OutboxEventService;
import br.com.ebc.core.limite.LimiteService;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TransferenciaServiceTest {

    private static final UUID CHAVE_IDEMPOTENCIA =
            UUID.fromString("6db9855d-694c-4c85-920a-c58d81e9de11");

    @Mock
    private ContaRepository contaRepository;

    @Mock
    private ClienteRepository clienteRepository;

    @Mock
    private TransacaoRepository transacaoRepository;

    @Mock
    private AuditLogger auditLogger;

    @Mock
    private TransferenciaIdempotenciaService idempotenciaService;

    @Mock
    private LancamentoContabilService lancamentoContabilService;

    @Mock
    private OutboxEventService outboxEventService;

    @Mock
    private LedgerSettlementEventPublisher ledgerSettlementEventPublisher;

    @Mock
    private LimiteService limiteService;

    @InjectMocks
    private TransferenciaService transferenciaService;

    @BeforeEach
    void fixarRelogioEmHorarioComercial() {
        transferenciaService.setClock(Clock.fixed(
                Instant.parse("2026-06-01T15:00:00Z"),
                ZoneId.of("America/Sao_Paulo")));
    }

    @Test
    void rejeitaValoresNulosNegativosEComPrecisaoIncompativelAntesDeAcessarContas() {
        assertThrows(BusinessException.class, () -> transferenciaService.transferir(
                new TransferenciaRequest("1001", "2002", null, "TED"),
                "titular@ebc.com", CHAVE_IDEMPOTENCIA));
        assertThrows(BusinessException.class, () -> transferenciaService.transferir(
                new TransferenciaRequest("1001", "2002", BigDecimal.ZERO, "TED"),
                "titular@ebc.com", CHAVE_IDEMPOTENCIA));
        assertThrows(BusinessException.class, () -> transferenciaService.transferir(
                new TransferenciaRequest("1001", "2002", new BigDecimal("-0.01"), "TED"),
                "titular@ebc.com", CHAVE_IDEMPOTENCIA));
        assertThrows(BusinessException.class, () -> transferenciaService.transferir(
                new TransferenciaRequest("1001", "2002", new BigDecimal("1.001"), "TED"),
                "titular@ebc.com", CHAVE_IDEMPOTENCIA));

        verifyNoInteractions(clienteRepository, contaRepository, transacaoRepository, auditLogger);
    }

    @Test
    void impedeTransferenciaQuandoContaDeOrigemNaoPertenceAoTitular() {
        Cliente titular = cliente(7L);
        Conta origem = conta(10L, 8L, "1001", new BigDecimal("100.00"));
        Conta destino = conta(11L, 9L, "2002", new BigDecimal("0.00"));
        when(clienteRepository.findByEmailIgnoreCase("titular@ebc.com")).thenReturn(List.of(titular));
        when(contaRepository.findByNumeroInForUpdate(anyList())).thenReturn(List.of(origem, destino));
        when(idempotenciaService.reservarOuConsultar(
                CHAVE_IDEMPOTENCIA, 7L, "1001", "2002", "10.00", "TED", "TRANSFERENCIA"))
                .thenReturn(Optional.empty());

        assertThrows(BusinessException.class, () -> transferenciaService.transferir(
                new TransferenciaRequest("1001", "2002", new BigDecimal("10.00"), "TED"),
                "titular@ebc.com", CHAVE_IDEMPOTENCIA));

        verify(contaRepository, never()).save(any(Conta.class));
        verify(transacaoRepository, never()).save(org.mockito.ArgumentMatchers.any(Transacao.class));
        verifyNoInteractions(
                lancamentoContabilService,
                outboxEventService,
                ledgerSettlementEventPublisher);
    }

    @Test
    void transfereValorComPrecisaoDecimalERegistraLedgerIdempotenciaEOutbox() {
        Cliente titular = cliente(7L);
        Conta origem = conta(10L, 7L, "1001", new BigDecimal("100.10"));
        Conta destino = conta(11L, 9L, "2002", new BigDecimal("5.00"));
        when(clienteRepository.findByEmailIgnoreCase("titular@ebc.com")).thenReturn(List.of(titular));
        when(contaRepository.findByNumeroInForUpdate(anyList())).thenReturn(List.of(destino, origem));
        when(idempotenciaService.reservarOuConsultar(
                CHAVE_IDEMPOTENCIA, 7L, "1001", "2002", "10.10", "TED", "TRANSFERENCIA"))
                .thenReturn(Optional.empty());
        when(transacaoRepository.save(any(Transacao.class)))
                .thenAnswer(invocation -> {
                    Transacao salva = invocation.getArgument(0);
                    salva.setId(301L);
                    return salva;
                });

        Transacao transacao = transferenciaService.transferir(
                new TransferenciaRequest("1001", "2002", new BigDecimal("10.10"), " TED "),
                "titular@ebc.com", CHAVE_IDEMPOTENCIA);

        assertEquals(new BigDecimal("90.00"), origem.getSaldo());
        assertEquals(new BigDecimal("15.10"), destino.getSaldo());
        assertEquals(new BigDecimal("10.10"), transacao.getValor());
        assertEquals("TED", transacao.getDescricao());
        assertNotNull(transacao.getNossoNumero());
        assertEquals(CHAVE_IDEMPOTENCIA, transacao.getChaveIdempotencia());
        verify(lancamentoContabilService).registrarTransferencia(
                transacao, origem, destino, new BigDecimal("10.10"));
        verify(idempotenciaService).vincularTransacao(CHAVE_IDEMPOTENCIA, 301L);
        verify(outboxEventService).enfileirar(eq("TRANSFERENCIA_CONCLUIDA"), eq(301L),
                org.mockito.ArgumentMatchers.argThat(payload -> payload.contains("\"transacaoId\":301")));
        verify(ledgerSettlementEventPublisher).publish(transacao);
        verifyNoInteractions(limiteService);
    }

    @Test
    void pixConsomeLimitesDiarioENoturnoDaContaDeOrigem() {
        prepararPixValido(new BigDecimal("10.10"), true);

        transferenciaService.transferirPix(
                new TransferenciaRequest("1001", "2002", new BigDecimal("10.10"), null),
                "titular@ebc.com", CHAVE_IDEMPOTENCIA);

        verify(limiteService).consumirPix(10L, new BigDecimal("10.10"));
    }

    @Test
    void pixAcimaDoLimiteNaoAlteraSaldosNemPersisteTransacao() {
        List<Conta> contas = prepararPixValido(new BigDecimal("10.10"), false);
        doThrow(new BusinessException("Limite diario excedido"))
                .when(limiteService).consumirPix(10L, new BigDecimal("10.10"));

        assertThrows(BusinessException.class, () -> transferenciaService.transferirPix(
                new TransferenciaRequest("1001", "2002", new BigDecimal("10.10"), null),
                "titular@ebc.com", CHAVE_IDEMPOTENCIA));

        assertEquals(new BigDecimal("100.00"), contas.get(0).getSaldo());
        assertEquals(new BigDecimal("5.00"), contas.get(1).getSaldo());
        verify(contaRepository, never()).save(any(Conta.class));
        verify(transacaoRepository, never()).save(any(Transacao.class));
        verifyNoInteractions(
                lancamentoContabilService,
                outboxEventService,
                ledgerSettlementEventPublisher);
    }

    @Test
    void repeticaoDePixIdempotenteNaoConsomeLimiteNovamente() {
        Cliente titular = cliente(7L);
        Transacao existente = new Transacao();
        existente.setId(301L);
        when(clienteRepository.findByEmailIgnoreCase("titular@ebc.com"))
                .thenReturn(List.of(titular));
        when(idempotenciaService.reservarOuConsultar(
                CHAVE_IDEMPOTENCIA, 7L, "1001", "2002", "10.10", "PIX", "PIX"))
                .thenReturn(Optional.of(301L));
        when(transacaoRepository.findById(301L)).thenReturn(Optional.of(existente));

        Transacao resposta = transferenciaService.transferirPix(
                new TransferenciaRequest("1001", "2002", new BigDecimal("10.10"), null),
                "titular@ebc.com", CHAVE_IDEMPOTENCIA);

        assertEquals(existente, resposta);
        verifyNoInteractions(
                contaRepository,
                limiteService,
                lancamentoContabilService,
                outboxEventService,
                ledgerSettlementEventPublisher);
    }

    @Test
    void repeticaoDuranteManutencaoDevolveTransacaoSemDebitarNovamente() {
        transferenciaService.setClock(Clock.fixed(
                Instant.parse("2026-06-02T02:55:00Z"),
                ZoneId.of("America/Sao_Paulo")));
        Cliente titular = cliente(7L);
        Transacao existente = new Transacao();
        existente.setId(301L);
        when(clienteRepository.findByEmailIgnoreCase("titular@ebc.com")).thenReturn(List.of(titular));
        when(idempotenciaService.reservarOuConsultar(
                CHAVE_IDEMPOTENCIA, 7L, "1001", "2002", "10.10", "TED", "TRANSFERENCIA"))
                .thenReturn(Optional.of(301L));
        when(transacaoRepository.findById(301L)).thenReturn(Optional.of(existente));

        Transacao resposta = transferenciaService.transferir(
                new TransferenciaRequest("1001", "2002", new BigDecimal("10.10"), "TED"),
                "titular@ebc.com", CHAVE_IDEMPOTENCIA);

        assertEquals(existente, resposta);
        verifyNoInteractions(
                contaRepository,
                lancamentoContabilService,
                outboxEventService,
                ledgerSettlementEventPublisher);
    }

    @Test
    void novaTransferenciaDuranteManutencaoContinuaBloqueada() {
        transferenciaService.setClock(Clock.fixed(
                Instant.parse("2026-06-02T02:55:00Z"),
                ZoneId.of("America/Sao_Paulo")));
        Cliente titular = cliente(7L);
        when(clienteRepository.findByEmailIgnoreCase("titular@ebc.com"))
                .thenReturn(List.of(titular));
        when(idempotenciaService.reservarOuConsultar(
                CHAVE_IDEMPOTENCIA, 7L, "1001", "2002", "10.10", "TED", "TRANSFERENCIA"))
                .thenReturn(Optional.empty());

        BusinessException exception = assertThrows(
                BusinessException.class,
                () -> transferenciaService.transferir(
                        new TransferenciaRequest(
                                "1001", "2002", new BigDecimal("10.10"), "TED"),
                        "titular@ebc.com", CHAVE_IDEMPOTENCIA));
        assertEquals(
                "Manutenção noturna: transferências indisponíveis das 23:50 às 00:10.",
                exception.getMessage());

        verifyNoInteractions(
                contaRepository,
                transacaoRepository,
                lancamentoContabilService,
                outboxEventService,
                ledgerSettlementEventPublisher,
                limiteService);
    }

    @Test
    void identificaAJanelaDeManutencaoQueAtravessaAMeiaNoite() {
        assertEquals(true, TransferenciaService.janelaManutencaoAtiva(LocalTime.of(23, 55)));
        assertEquals(true, TransferenciaService.janelaManutencaoAtiva(LocalTime.of(0, 5)));
        assertEquals(false, TransferenciaService.janelaManutencaoAtiva(LocalTime.of(0, 10)));
        assertEquals(false, TransferenciaService.janelaManutencaoAtiva(LocalTime.of(12, 0)));
    }

    private Cliente cliente(Long id) {
        Cliente cliente = new Cliente();
        cliente.setId(id);
        cliente.setEmail("titular@ebc.com");
        return cliente;
    }

    private List<Conta> prepararPixValido(BigDecimal valor, boolean persistirTransacao) {
        Cliente titular = cliente(7L);
        Conta origem = conta(10L, 7L, "1001", new BigDecimal("100.00"));
        Conta destino = conta(11L, 9L, "2002", new BigDecimal("5.00"));
        when(clienteRepository.findByEmailIgnoreCase("titular@ebc.com"))
                .thenReturn(List.of(titular));
        when(contaRepository.findByNumeroInForUpdate(anyList()))
                .thenReturn(List.of(origem, destino));
        when(idempotenciaService.reservarOuConsultar(
                CHAVE_IDEMPOTENCIA, 7L, "1001", "2002", valor.toPlainString(), "PIX", "PIX"))
                .thenReturn(Optional.empty());
        if (persistirTransacao) {
            when(transacaoRepository.save(any(Transacao.class)))
                    .thenAnswer(invocation -> {
                        Transacao salva = invocation.getArgument(0);
                        salva.setId(301L);
                        return salva;
                    });
        }
        return List.of(origem, destino);
    }

    private Conta conta(Long id, Long clienteId, String numero, BigDecimal saldo) {
        Conta conta = new Conta();
        conta.setId(id);
        conta.setClienteId(clienteId);
        conta.setNumero(numero);
        conta.setSaldo(saldo);
        conta.setStatus("ATIVA");
        return conta;
    }
}

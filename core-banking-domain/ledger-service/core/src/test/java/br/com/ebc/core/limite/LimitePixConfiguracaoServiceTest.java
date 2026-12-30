// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.limite;

import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import br.com.ebc.core.ledger.OutboxEventService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LimitePixConfiguracaoServiceTest {

    private static final LocalDateTime AGORA =
            LocalDateTime.of(2026, 12, 12, 2, 30);

    @Mock
    private ClienteRepository clienteRepository;

    @Mock
    private ContaRepository contaRepository;

    @Mock
    private LimitePixConfiguracaoRepository configuracaoRepository;

    @Mock
    private LimitePixAlteracaoRepository alteracaoRepository;

    @Mock
    private LimiteDiarioRepository limiteDiarioRepository;

    @Mock
    private LimiteNoturnoPixRepository limiteNoturnoRepository;

    @Mock
    private OutboxEventService outboxEventService;

    @InjectMocks
    private LimitePixConfiguracaoService service;

    @BeforeEach
    void prepararRelogio() {
        service.setClock(Clock.fixed(
                Instant.parse("2026-12-12T05:30:00Z"),
                ZoneId.of("America/Sao_Paulo")));
        lenient().when(clienteRepository.findByEmailIgnoreCase("cliente@ebc.com"))
                .thenReturn(List.of(cliente()));
        lenient().when(contaRepository.findById(41L)).thenReturn(Optional.of(conta()));
        lenient().when(contaRepository.findByIdForUpdate(41L))
                .thenReturn(Optional.of(conta()));
        lenient().when(alteracaoRepository.save(any(LimitePixAlteracao.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void consultaLimitesPadraoSemCriarConfiguracaoPersistida() {
        when(configuracaoRepository.findByIdForUpdate(41L)).thenReturn(Optional.empty());

        LimitePixResponse resposta = service.consultar("cliente@ebc.com", 41L);

        assertAll(
                () -> assertEquals(new BigDecimal("20000.00"), resposta.limiteDiario()),
                () -> assertEquals(new BigDecimal("1000.00"), resposta.limiteNoturno()),
                () -> assertNull(resposta.limiteDiarioPendente()),
                () -> assertNull(resposta.limiteNoturnoPendente()));
        verify(configuracaoRepository, never()).save(any());
    }

    @Test
    void retornaConsumoESaldoDosLimitesNaJanelaLocalAtual() {
        when(configuracaoRepository.findByIdForUpdate(41L))
                .thenReturn(Optional.of(configuracao("10000.00", "500.00")));
        when(limiteDiarioRepository.findByContaIdAndData(41L, LocalDate.of(2026, 12, 12)))
                .thenReturn(limiteDiario(41L, LocalDate.of(2026, 12, 12), "7500.00"));
        when(limiteNoturnoRepository.findByContaIdAndDataJanela(
                41L, LocalDate.of(2026, 12, 11)))
                .thenReturn(limiteNoturno(41L, LocalDate.of(2026, 12, 11), "300.00"));

        LimitePixResponse resposta = service.consultar("cliente@ebc.com", 41L);

        assertAll(
                () -> assertEquals(new BigDecimal("7500.00"), resposta.utilizadoDiario()),
                () -> assertEquals(new BigDecimal("2500.00"), resposta.restanteDiario()),
                () -> assertEquals(new BigDecimal("300.00"), resposta.utilizadoNoturno()),
                () -> assertEquals(new BigDecimal("200.00"), resposta.restanteNoturno()),
                () -> assertEquals(LocalDate.of(2026, 12, 11), resposta.dataJanelaNoturna()),
                () -> assertTrue(resposta.periodoNoturno()));
    }

    @Test
    void naoExibeSaldoNegativoQuandoConsumoSuperaLimiteReduzido() {
        when(configuracaoRepository.findByIdForUpdate(41L))
                .thenReturn(Optional.of(configuracao("100.00", "50.00")));
        when(limiteDiarioRepository.findByContaIdAndData(41L, LocalDate.of(2026, 12, 12)))
                .thenReturn(limiteDiario(41L, LocalDate.of(2026, 12, 12), "125.00"));
        when(limiteNoturnoRepository.findByContaIdAndDataJanela(
                41L, LocalDate.of(2026, 12, 11)))
                .thenReturn(limiteNoturno(41L, LocalDate.of(2026, 12, 11), "70.00"));

        LimitePixResponse resposta = service.consultar("cliente@ebc.com", 41L);

        assertEquals(BigDecimal.ZERO.setScale(2), resposta.restanteDiario());
        assertEquals(BigDecimal.ZERO.setScale(2), resposta.restanteNoturno());
    }

    @Test
    void aplicaReducoesImediatamenteEAgendaAumentosParaVinteEQuatroHoras() {
        when(configuracaoRepository.findByIdForUpdate(41L))
                .thenReturn(Optional.of(configuracao("12000.00", "800.00")));
        when(configuracaoRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        LimitePixResponse resposta = service.solicitar(
                "cliente@ebc.com",
                41L,
                new LimitePixRequest(
                        new BigDecimal("10000.00"),
                        new BigDecimal("1000.00")));

        assertAll(
                () -> assertEquals(new BigDecimal("10000.00"), resposta.limiteDiario()),
                () -> assertNull(resposta.limiteDiarioPendente()),
                () -> assertEquals(new BigDecimal("800.00"), resposta.limiteNoturno()),
                () -> assertEquals(new BigDecimal("1000.00"), resposta.limiteNoturnoPendente()),
                () -> assertEquals(AGORA.plusHours(24), resposta.limiteNoturnoEfetivoEm()));
        verify(configuracaoRepository).save(any(LimitePixConfiguracao.class));
    }

    @Test
    void mantemLimiteAtualAteADataDeEfetivacaoDoAumento() {
        LimitePixConfiguracao configuracao = configuracao("15000.00", "800.00");
        configuracao.setLimiteDiarioPendente(new BigDecimal("19000.00"));
        configuracao.setLimiteDiarioEfetivoEm(AGORA.plusHours(24));
        configuracao.setLimiteNoturnoPendente(new BigDecimal("1000.00"));
        configuracao.setLimiteNoturnoEfetivoEm(AGORA.plusHours(24));
        when(configuracaoRepository.findByIdForUpdate(41L)).thenReturn(Optional.of(configuracao));

        LimitePixConfiguracaoService.LimitesAtivos ativos =
                service.obterLimitesAtivos(41L, AGORA.plusHours(23));

        assertEquals(new BigDecimal("15000.00"), ativos.diario());
        assertEquals(new BigDecimal("800.00"), ativos.noturno());
        verify(configuracaoRepository, never()).save(any());
    }

    @Test
    void ativaAumentoNoPrazoExatoEGravaNovoLimiteParaAsProximasOperacoes() {
        LimitePixConfiguracao configuracao = configuracao("20000.00", "800.00");
        configuracao.setLimiteNoturnoPendente(new BigDecimal("1000.00"));
        configuracao.setLimiteNoturnoEfetivoEm(AGORA);
        when(configuracaoRepository.findByIdForUpdate(41L)).thenReturn(Optional.of(configuracao));
        when(configuracaoRepository.save(configuracao)).thenReturn(configuracao);

        LimitePixConfiguracaoService.LimitesAtivos ativos =
                service.obterLimitesAtivos(41L, AGORA);

        assertEquals(new BigDecimal("1000.00"), ativos.noturno());
        assertNull(configuracao.getLimiteNoturnoPendente());
        assertNull(configuracao.getLimiteNoturnoEfetivoEm());
        verify(configuracaoRepository).save(configuracao);
    }

    @Test
    void repetirOMesmoAumentoNaoReiniciaOPrazoDeEspera() {
        LimitePixConfiguracao configuracao = configuracao("20000.00", "800.00");
        LocalDateTime prazoOriginal = AGORA.plusHours(20);
        configuracao.setLimiteNoturnoPendente(new BigDecimal("1000.00"));
        configuracao.setLimiteNoturnoEfetivoEm(prazoOriginal);
        when(configuracaoRepository.findByIdForUpdate(41L)).thenReturn(Optional.of(configuracao));
        when(configuracaoRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        LimitePixResponse resposta = service.solicitar(
                "cliente@ebc.com",
                41L,
                new LimitePixRequest(
                        new BigDecimal("20000.00"),
                        new BigDecimal("1000.00")));

        assertEquals(prazoOriginal, resposta.limiteNoturnoEfetivoEm());
    }

    @Test
    void registraAlteracoesDeLimiteEPublicaEventosNaOutbox() {
        when(configuracaoRepository.findByIdForUpdate(41L))
                .thenReturn(Optional.of(configuracao("12000.00", "800.00")));
        when(configuracaoRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(alteracaoRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        service.solicitar(
                "cliente@ebc.com",
                41L,
                new LimitePixRequest(
                        new BigDecimal("10000.00"),
                        new BigDecimal("1000.00")));

        ArgumentCaptor<LimitePixAlteracao> alteracoes =
                ArgumentCaptor.forClass(LimitePixAlteracao.class);
        verify(alteracaoRepository, times(2)).save(alteracoes.capture());
        assertAll(
                () -> assertEquals(LimitePixAlteracao.DIARIO,
                        alteracoes.getAllValues().get(0).getTipo()),
                () -> assertEquals(LimitePixAlteracao.APLICADA,
                        alteracoes.getAllValues().get(0).getStatus()),
                () -> assertEquals(new BigDecimal("12000.00"),
                        alteracoes.getAllValues().get(0).getValorAnterior()),
                () -> assertEquals(new BigDecimal("10000.00"),
                        alteracoes.getAllValues().get(0).getValorSolicitado()),
                () -> assertEquals(LimitePixAlteracao.PENDENTE,
                        alteracoes.getAllValues().get(1).getStatus()),
                () -> assertEquals(AGORA.plusHours(24),
                        alteracoes.getAllValues().get(1).getEfetivoEm()));

        ArgumentCaptor<String> payloads = ArgumentCaptor.forClass(String.class);
        verify(outboxEventService, times(2)).enfileirar(
                eq("PIX_LIMITE_ALTERACAO"), eq(41L), payloads.capture());
        assertEquals(2, payloads.getAllValues().size());
        org.junit.jupiter.api.Assertions.assertTrue(
                payloads.getAllValues().get(0).contains("\"status\":\"APLICADA\""));
        org.junit.jupiter.api.Assertions.assertTrue(
                payloads.getAllValues().get(1).contains("\"status\":\"PENDENTE\""));
    }

    @Test
    void confirmaNaTrilhaEOutboxQuandoAumentoPendenteSeTornaEfetivo() {
        LimitePixConfiguracao configuracao = configuracao("20000.00", "800.00");
        configuracao.setLimiteNoturnoPendente(new BigDecimal("1000.00"));
        configuracao.setLimiteNoturnoEfetivoEm(AGORA);
        LimitePixAlteracao alteracao = alteracao(
                LimitePixAlteracao.NOTURNO,
                LimitePixAlteracao.PENDENTE,
                "800.00",
                "1000.00");
        when(configuracaoRepository.findByIdForUpdate(41L)).thenReturn(Optional.of(configuracao));
        when(configuracaoRepository.save(configuracao)).thenReturn(configuracao);
        when(alteracaoRepository.findTopByContaIdAndTipoAndStatusOrderBySolicitadoEmDescIdDesc(
                41L, LimitePixAlteracao.NOTURNO, LimitePixAlteracao.PENDENTE))
                .thenReturn(Optional.of(alteracao));
        when(alteracaoRepository.save(alteracao)).thenReturn(alteracao);

        service.obterLimitesAtivos(41L, AGORA);

        assertEquals(LimitePixAlteracao.APLICADA, alteracao.getStatus());
        assertEquals(AGORA, alteracao.getFinalizadaEm());
        verify(outboxEventService).enfileirar(
                eq("PIX_LIMITE_ALTERACAO"), eq(41L), any(String.class));
    }

    @Test
    void reducaoDeLimiteCancelaAumentoPendente() {
        LimitePixConfiguracao configuracao = configuracao("20000.00", "500.00");
        configuracao.setLimiteNoturnoPendente(new BigDecimal("900.00"));
        configuracao.setLimiteNoturnoEfetivoEm(AGORA.plusHours(12));
        LimitePixAlteracao pendente = alteracao(
                LimitePixAlteracao.NOTURNO,
                LimitePixAlteracao.PENDENTE,
                "500.00",
                "900.00");
        when(configuracaoRepository.findByIdForUpdate(41L))
                .thenReturn(Optional.of(configuracao));
        when(configuracaoRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(alteracaoRepository.findTopByContaIdAndTipoAndStatusOrderBySolicitadoEmDescIdDesc(
                41L, LimitePixAlteracao.NOTURNO, LimitePixAlteracao.PENDENTE))
                .thenReturn(Optional.of(pendente));
        when(alteracaoRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        LimitePixResponse resposta = service.solicitar(
                "cliente@ebc.com",
                41L,
                new LimitePixRequest(
                        new BigDecimal("20000.00"),
                        new BigDecimal("400.00")));

        assertEquals(new BigDecimal("400.00"), resposta.limiteNoturno());
        assertNull(resposta.limiteNoturnoPendente());
        assertNull(resposta.limiteNoturnoEfetivoEm());
        assertEquals(LimitePixAlteracao.CANCELADA, pendente.getStatus());
        verify(alteracaoRepository, times(2)).save(any(LimitePixAlteracao.class));
    }

    @Test
    void historicoRetornaApenasAlteracoesDaContaAutorizada() {
        LimitePixAlteracao alteracao = alteracao(
                LimitePixAlteracao.DIARIO,
                LimitePixAlteracao.APLICADA,
                "20000.00",
                "12000.00");
        when(alteracaoRepository.findTop50ByContaIdOrderBySolicitadoEmDescIdDesc(41L))
                .thenReturn(List.of(alteracao));

        List<LimitePixAlteracaoResponse> historico =
                service.historico("cliente@ebc.com", 41L);

        assertEquals(1, historico.size());
        assertEquals(LimitePixAlteracao.DIARIO, historico.get(0).tipo());
        assertEquals(new BigDecimal("12000.00"), historico.get(0).valorSolicitado());
    }

    @Test
    void rejeitaContaDeOutroTitularSemLerOuGravarConfiguracao() {
        Conta conta = conta();
        conta.setClienteId(99L);
        when(contaRepository.findById(41L)).thenReturn(Optional.of(conta));

        assertThrows(BusinessException.class,
                () -> service.consultar("cliente@ebc.com", 41L));

        verify(configuracaoRepository, never()).findByIdForUpdate(41L);
        verify(configuracaoRepository, never()).save(any());
    }

    @Test
    void rejeitaLimiteAcimaDoPadraoEValorComMaisDeDuasCasas() {
        assertAll(
                () -> assertThrows(BusinessException.class, () -> service.solicitar(
                        "cliente@ebc.com",
                        41L,
                        new LimitePixRequest(
                                new BigDecimal("20000.01"),
                                new BigDecimal("1000.00")))),
                () -> assertThrows(BusinessException.class, () -> service.solicitar(
                        "cliente@ebc.com",
                        41L,
                        new LimitePixRequest(
                                new BigDecimal("15000.001"),
                                new BigDecimal("1000.00")))));

        verify(configuracaoRepository, never()).save(any());
    }

    private Cliente cliente() {
        Cliente cliente = new Cliente();
        cliente.setId(7L);
        return cliente;
    }

    private Conta conta() {
        Conta conta = new Conta();
        conta.setId(41L);
        conta.setClienteId(7L);
        return conta;
    }

    private LimitePixConfiguracao configuracao(String diario, String noturno) {
        LimitePixConfiguracao configuracao = new LimitePixConfiguracao();
        configuracao.setContaId(41L);
        configuracao.setLimiteDiario(new BigDecimal(diario));
        configuracao.setLimiteNoturno(new BigDecimal(noturno));
        configuracao.setAtualizadoEm(AGORA);
        return configuracao;
    }

    private LimitePixAlteracao alteracao(
            String tipo,
            String status,
            String anterior,
            String solicitado) {
        LimitePixAlteracao alteracao = new LimitePixAlteracao();
        alteracao.setContaId(41L);
        alteracao.setTipo(tipo);
        alteracao.setValorAnterior(new BigDecimal(anterior));
        alteracao.setValorSolicitado(new BigDecimal(solicitado));
        alteracao.setStatus(status);
        alteracao.setSolicitadoEm(AGORA);
        alteracao.setEfetivoEm(AGORA.plusHours(24));
        return alteracao;
    }

    private LimiteDiario limiteDiario(Long contaId, LocalDate data, String total) {
        LimiteDiario limite = new LimiteDiario();
        limite.setContaId(contaId);
        limite.setData(data);
        limite.setTotal(new BigDecimal(total));
        return limite;
    }

    private LimiteNoturnoPix limiteNoturno(Long contaId, LocalDate data, String total) {
        LimiteNoturnoPix limite = new LimiteNoturnoPix();
        limite.setContaId(contaId);
        limite.setDataJanela(data);
        limite.setTotal(new BigDecimal(total));
        return limite;
    }
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.limite;

import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.pix.engine.PixLimitCalculatorService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;

@ExtendWith(MockitoExtension.class)
class LimiteServiceTest {

    @Mock
    private LimiteDiarioRepository repo;

    @Mock
    private LimiteNoturnoPixRepository limiteNoturnoRepository;

    @Mock
    private LimitePixConfiguracaoService limitePixConfiguracaoService;

    @InjectMocks
    private LimiteService service;

    @org.junit.jupiter.api.BeforeEach
    void configurarLimitesPadrao() {
        lenient().when(limitePixConfiguracaoService.obterLimitesAtivos(
                anyLong(), any(LocalDateTime.class)))
                .thenReturn(new LimitePixConfiguracaoService.LimitesAtivos(
                        new BigDecimal("20000.00"), new BigDecimal("1000.00")));
    }

    @Test
    void consomeLimiteDeContaSemRegistroHoje() {
        when(repo.findByContaIdAndData(anyLong(), any(LocalDate.class))).thenReturn(null);

        service.consumir(1L, new BigDecimal("500.00"));
    }

    @Test
    void restanteSemRegistroEhOLimiteCheio() {
        when(repo.findByContaIdAndData(anyLong(), any(LocalDate.class))).thenReturn(null);

        assertEquals(new BigDecimal("20000.00"), service.restante(1L));
    }

    @Test
    void estouraLimiteDiario() {
        LimiteDiario l = new LimiteDiario();
        l.setContaId(1L);
        l.setData(LocalDate.now());
        l.setTotal(new BigDecimal("19900.00"));
        when(repo.findByContaIdAndData(anyLong(), any(LocalDate.class))).thenReturn(l);

        assertThrows(BusinessException.class,
                () -> service.consumir(1L, new BigDecimal("200.00")));
    }

    @Test
    void pixDuranteODiaAtualizaSomenteOTotalDiario() {
        fixarRelogio("2026-12-07T21:59:00Z");
        when(repo.findByContaIdAndData(1L, LocalDate.of(2026, 12, 7))).thenReturn(null);

        service.consumirPix(1L, new BigDecimal("125.40"));

        var limiteSalvo = org.mockito.ArgumentCaptor.forClass(LimiteDiario.class);
        verify(repo).save(limiteSalvo.capture());
        assertAll(
                () -> assertEquals(1L, limiteSalvo.getValue().getContaId()),
                () -> assertEquals(LocalDate.of(2026, 12, 7), limiteSalvo.getValue().getData()),
                () -> assertEquals(new BigDecimal("125.40"), limiteSalvo.getValue().getTotal()));
        verifyNoInteractions(limiteNoturnoRepository);
    }

    @Test
    void pixNoInicioDaJanelaNoturnaRegistraAmbosOsLimites() {
        fixarRelogio("2026-12-07T23:00:00Z");
        when(repo.findByContaIdAndData(1L, LocalDate.of(2026, 12, 7))).thenReturn(null);
        when(limiteNoturnoRepository.findByContaIdAndDataJanela(
                1L, LocalDate.of(2026, 12, 7))).thenReturn(null);

        service.consumirPix(1L, new BigDecimal("80.25"));

        var limiteDiarioSalvo = org.mockito.ArgumentCaptor.forClass(LimiteDiario.class);
        var limiteNoturnoSalvo = org.mockito.ArgumentCaptor.forClass(LimiteNoturnoPix.class);
        verify(repo).save(limiteDiarioSalvo.capture());
        verify(limiteNoturnoRepository).save(limiteNoturnoSalvo.capture());
        assertAll(
                () -> assertEquals(LocalDate.of(2026, 12, 7),
                        limiteDiarioSalvo.getValue().getData()),
                () -> assertEquals(new BigDecimal("80.25"),
                        limiteDiarioSalvo.getValue().getTotal()),
                () -> assertEquals(LocalDate.of(2026, 12, 7),
                        limiteNoturnoSalvo.getValue().getDataJanela()),
                () -> assertEquals(new BigDecimal("80.25"),
                        limiteNoturnoSalvo.getValue().getTotal()));
    }

    @Test
    void pixDeMadrugadaPertenceAJanelaNoturnaDoDiaAnterior() {
        fixarRelogio("2026-12-07T05:00:00Z");
        when(repo.findByContaIdAndData(1L, LocalDate.of(2026, 12, 7))).thenReturn(null);
        when(limiteNoturnoRepository.findByContaIdAndDataJanela(
                1L, LocalDate.of(2026, 12, 6))).thenReturn(null);

        service.consumirPix(1L, new BigDecimal("12.00"));

        var limiteNoturnoSalvo = org.mockito.ArgumentCaptor.forClass(LimiteNoturnoPix.class);
        verify(limiteNoturnoRepository).save(limiteNoturnoSalvo.capture());
        assertEquals(LocalDate.of(2026, 12, 6),
                limiteNoturnoSalvo.getValue().getDataJanela());
    }

    @Test
    void pixAsCincoEQuarentaENoveAindaPertenceAJanelaAnterior() {
        fixarRelogio("2026-12-07T08:59:00Z");
        when(repo.findByContaIdAndData(1L, LocalDate.of(2026, 12, 7))).thenReturn(null);
        when(limiteNoturnoRepository.findByContaIdAndDataJanela(
                1L, LocalDate.of(2026, 12, 6))).thenReturn(null);

        service.consumirPix(1L, new BigDecimal("5.00"));

        var limiteNoturnoSalvo = org.mockito.ArgumentCaptor.forClass(LimiteNoturnoPix.class);
        verify(limiteNoturnoRepository).save(limiteNoturnoSalvo.capture());
        assertEquals(LocalDate.of(2026, 12, 6),
                limiteNoturnoSalvo.getValue().getDataJanela());
    }

    @Test
    void limiteNoturnoNaoEConsultadoAsSeisDaManhaNemAsOitoDaNoiteMenosUmSegundo() {
        fixarRelogio("2026-12-07T09:00:00Z");
        when(repo.findByContaIdAndData(1L, LocalDate.of(2026, 12, 7))).thenReturn(null);

        service.consumirPix(1L, new BigDecimal("1.00"));

        verifyNoInteractions(limiteNoturnoRepository);

        fixarRelogio("2026-12-07T22:59:59Z");
        service.consumirPix(1L, new BigDecimal("1.00"));

        verifyNoInteractions(limiteNoturnoRepository);
    }

    @Test
    void rejeitaPixQueUltrapassaOLimiteNoturnoAntesDePersistir() {
        fixarRelogio("2026-12-08T02:00:00Z");
        LimiteDiario diario = limiteDiario(1L, LocalDate.of(2026, 12, 7), "200.00");
        LimiteNoturnoPix noturno = limiteNoturno(1L, LocalDate.of(2026, 12, 7), "950.00");
        when(repo.findByContaIdAndData(1L, LocalDate.of(2026, 12, 7))).thenReturn(diario);
        when(limiteNoturnoRepository.findByContaIdAndDataJanela(
                1L, LocalDate.of(2026, 12, 7))).thenReturn(noturno);

        BusinessException erro = assertThrows(BusinessException.class,
                () -> service.consumirPix(1L, new BigDecimal("100.01")));

        assertEquals("Limite noturno PIX excedido.", erro.getMessage());
        verify(repo, never()).save(any(LimiteDiario.class));
        verify(limiteNoturnoRepository, never()).save(any(LimiteNoturnoPix.class));
    }

    @Test
    void rejeitaPixQueUltrapassaOLimiteDiarioMesmoForaDaJanelaNoturna() {
        fixarRelogio("2026-12-07T21:00:00Z");
        LimiteDiario diario = limiteDiario(1L, LocalDate.of(2026, 12, 7), "19999.99");
        when(repo.findByContaIdAndData(1L, LocalDate.of(2026, 12, 7))).thenReturn(diario);

        BusinessException erro = assertThrows(BusinessException.class,
                () -> service.consumirPix(1L, new BigDecimal("0.02")));

        assertEquals("Limite diario PIX excedido.", erro.getMessage());
        verify(repo, never()).save(any(LimiteDiario.class));
        verifyNoInteractions(limiteNoturnoRepository);
    }

    @Test
    void aplicaLimiteDiarioPersonalizadoAoAutorizarPix() {
        fixarRelogio("2026-12-07T21:00:00Z");
        LimiteDiario diario = limiteDiario(1L, LocalDate.of(2026, 12, 7), "149.99");
        when(repo.findByContaIdAndData(1L, LocalDate.of(2026, 12, 7))).thenReturn(diario);
        when(limitePixConfiguracaoService.obterLimitesAtivos(
                1L, LocalDateTime.of(2026, 12, 7, 21, 0)))
                .thenReturn(new LimitePixConfiguracaoService.LimitesAtivos(
                        new BigDecimal("150.00"), new BigDecimal("1000.00")));

        BusinessException erro = assertThrows(BusinessException.class,
                () -> service.consumirPix(1L, new BigDecimal("0.02")));

        assertEquals("Limite diario PIX excedido.", erro.getMessage());
        verify(repo, never()).save(any(LimiteDiario.class));
        verifyNoInteractions(limiteNoturnoRepository);
    }

    @Test
    void avaliacaoPreviaAprovadaCalculaSaldoSemConsumirLimite() {
        fixarRelogio("2026-12-07T21:00:00Z");
        LimiteDiario diario = limiteDiario(1L, LocalDate.of(2026, 12, 7), "100.00");
        when(repo.findByContaIdAndData(1L, LocalDate.of(2026, 12, 7))).thenReturn(diario);
        when(limitePixConfiguracaoService.obterLimitesAtivos(
                1L, LocalDateTime.of(2026, 12, 7, 21, 0)))
                .thenReturn(new LimitePixConfiguracaoService.LimitesAtivos(
                        new BigDecimal("20000.00"), new BigDecimal("1000.00")));

        LimitePixAvaliacaoResponse resposta =
                service.avaliarPix(1L, "titular@ebc.com", new BigDecimal("0.02"));

        assertAll(
                () -> assertTrue(resposta.aprovada()),
                () -> assertEquals(
                        PixLimitCalculatorService.LimitReason.APPROVED, resposta.motivo()),
                () -> assertEquals(new BigDecimal("19899.98"), resposta.restanteDiario()),
                () -> assertFalse(resposta.periodoNoturno()));
        verify(limitePixConfiguracaoService).validarTitular("titular@ebc.com", 1L);
        verify(repo, never()).save(any(LimiteDiario.class));
        verifyNoInteractions(limiteNoturnoRepository);
    }

    @Test
    void avaliacaoPreviaInformaLimiteNoturnoSemGravarConsumo() {
        fixarRelogio("2026-12-07T23:00:00Z");
        when(repo.findByContaIdAndData(1L, LocalDate.of(2026, 12, 7)))
                .thenReturn(limiteDiario(1L, LocalDate.of(2026, 12, 7), "100.00"));
        when(limiteNoturnoRepository.findByContaIdAndDataJanela(
                1L, LocalDate.of(2026, 12, 7)))
                .thenReturn(limiteNoturno(1L, LocalDate.of(2026, 12, 7), "999.50"));
        when(limitePixConfiguracaoService.obterLimitesAtivos(
                1L, LocalDateTime.of(2026, 12, 7, 23, 0)))
                .thenReturn(new LimitePixConfiguracaoService.LimitesAtivos(
                        new BigDecimal("20000.00"), new BigDecimal("1000.00")));

        LimitePixAvaliacaoResponse resposta =
                service.avaliarPix(1L, "titular@ebc.com", BigDecimal.ONE);

        assertAll(
                () -> assertFalse(resposta.aprovada()),
                () -> assertEquals(
                        PixLimitCalculatorService.LimitReason.NIGHT_LIMIT_EXCEEDED,
                        resposta.motivo()),
                () -> assertEquals(new BigDecimal("0.50"), resposta.restanteNoturno()),
                () -> assertTrue(resposta.periodoNoturno()));
        verify(repo, never()).save(any(LimiteDiario.class));
        verify(limiteNoturnoRepository, never()).save(any(LimiteNoturnoPix.class));
    }

    @Test
    void permiteConsumoExatoDoSaldoNoturnoDisponivel() {
        fixarRelogio("2026-12-07T23:00:00Z");
        LimiteDiario diario = limiteDiario(1L, LocalDate.of(2026, 12, 7), "100.00");
        LimiteNoturnoPix noturno = limiteNoturno(1L, LocalDate.of(2026, 12, 7), "999.99");
        when(repo.findByContaIdAndData(1L, LocalDate.of(2026, 12, 7))).thenReturn(diario);
        when(limiteNoturnoRepository.findByContaIdAndDataJanela(
                1L, LocalDate.of(2026, 12, 7))).thenReturn(noturno);

        service.consumirPix(1L, new BigDecimal("0.01"));

        assertEquals(new BigDecimal("100.01"), diario.getTotal());
        assertEquals(new BigDecimal("1000.00"), noturno.getTotal());
    }

    @Test
    void somaOperacaoNoturnaAosRegistrosExistentesSemMudarSuasChaves() {
        fixarRelogio("2026-12-08T02:00:00Z");
        LimiteDiario diario = limiteDiario(1L, LocalDate.of(2026, 12, 7), "200.00");
        LimiteNoturnoPix noturno = limiteNoturno(1L, LocalDate.of(2026, 12, 7), "300.00");
        when(repo.findByContaIdAndData(1L, LocalDate.of(2026, 12, 7))).thenReturn(diario);
        when(limiteNoturnoRepository.findByContaIdAndDataJanela(
                1L, LocalDate.of(2026, 12, 7))).thenReturn(noturno);

        service.consumirPix(1L, new BigDecimal("24.90"));

        assertAll(
                () -> assertEquals(1L, diario.getContaId()),
                () -> assertEquals(LocalDate.of(2026, 12, 7), diario.getData()),
                () -> assertEquals(new BigDecimal("224.90"), diario.getTotal()),
                () -> assertEquals(1L, noturno.getContaId()),
                () -> assertEquals(LocalDate.of(2026, 12, 7), noturno.getDataJanela()),
                () -> assertEquals(new BigDecimal("324.90"), noturno.getTotal()));
        verify(repo).save(diario);
        verify(limiteNoturnoRepository).save(noturno);
    }

    @Test
    void aceitaConsumoDiarioExatoQuandoOperacaoOcorreForaDaJanelaNoturna() {
        fixarRelogio("2026-12-07T15:00:00Z");
        LimiteDiario diario = limiteDiario(1L, LocalDate.of(2026, 12, 7), "19999.99");
        when(repo.findByContaIdAndData(1L, LocalDate.of(2026, 12, 7))).thenReturn(diario);

        service.consumirPix(1L, new BigDecimal("0.01"));

        assertEquals(new BigDecimal("20000.00"), diario.getTotal());
        verify(repo).save(diario);
        verifyNoInteractions(limiteNoturnoRepository);
    }

    @Test
    void rejeitaIdentificadorEValorPixInvalidosSemConsultarRepositorios() {
        assertAll(
                () -> assertThrows(BusinessException.class,
                        () -> service.consumirPix(null, new BigDecimal("1.00"))),
                () -> assertThrows(BusinessException.class,
                        () -> service.consumirPix(0L, new BigDecimal("1.00"))),
                () -> assertThrows(BusinessException.class,
                        () -> service.consumirPix(1L, null)),
                () -> assertThrows(BusinessException.class,
                        () -> service.consumirPix(1L, BigDecimal.ZERO)),
                () -> assertThrows(BusinessException.class,
                        () -> service.consumirPix(1L, new BigDecimal("1.001"))));

        verifyNoInteractions(repo, limiteNoturnoRepository);
    }

    @Test
    void acumulaVinteMilOperacoesNoturnasAteOLimiteERejeitaASeguinte() {
        fixarRelogio("2026-12-07T23:00:00Z");
        Map<LocalDate, LimiteDiario> limitesDiarios = new HashMap<>();
        Map<LocalDate, LimiteNoturnoPix> limitesNoturnos = new HashMap<>();
        doAnswer(invocacao -> limitesDiarios.get(invocacao.getArgument(1)))
                .when(repo).findByContaIdAndData(anyLong(), any(LocalDate.class));
        doAnswer(invocacao -> {
            LimiteDiario limite = invocacao.getArgument(0);
            limitesDiarios.put(limite.getData(), limite);
            return limite;
        }).when(repo).save(any(LimiteDiario.class));
        doAnswer(invocacao -> limitesNoturnos.get(invocacao.getArgument(1)))
                .when(limiteNoturnoRepository)
                .findByContaIdAndDataJanela(anyLong(), any(LocalDate.class));
        doAnswer(invocacao -> {
            LimiteNoturnoPix limite = invocacao.getArgument(0);
            limitesNoturnos.put(limite.getDataJanela(), limite);
            return limite;
        }).when(limiteNoturnoRepository).save(any(LimiteNoturnoPix.class));

        for (int operacao = 0; operacao < 20_000; operacao++) {
            service.consumirPix(1L, new BigDecimal("0.05"));
        }

        assertEquals(new BigDecimal("1000.00"),
                limitesNoturnos.get(LocalDate.of(2026, 12, 7)).getTotal());
        assertEquals(new BigDecimal("1000.00"),
                limitesDiarios.get(LocalDate.of(2026, 12, 7)).getTotal());
        assertThrows(BusinessException.class,
                () -> service.consumirPix(1L, new BigDecimal("0.05")));
        verify(repo, times(20_000)).save(any(LimiteDiario.class));
        verify(limiteNoturnoRepository, times(20_000)).save(any(LimiteNoturnoPix.class));
    }

    private void fixarRelogio(String instante) {
        service.setClock(Clock.fixed(Instant.parse(instante), ZoneId.of("UTC")));
    }

    private LimiteDiario limiteDiario(Long contaId, LocalDate data, String total) {
        LimiteDiario limite = new LimiteDiario();
        limite.setContaId(contaId);
        limite.setData(data);
        limite.setTotal(new BigDecimal(total));
        return limite;
    }

    private LimiteNoturnoPix limiteNoturno(Long contaId, LocalDate dataJanela, String total) {
        LimiteNoturnoPix limite = new LimiteNoturnoPix();
        limite.setContaId(contaId);
        limite.setDataJanela(dataJanela);
        limite.setTotal(new BigDecimal(total));
        return limite;
    }
}

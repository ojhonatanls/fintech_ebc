// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.limite;

import br.com.ebc.pix.engine.PixLimitCalculatorService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PixLimitCalculatorServiceTest {

    private final PixLimitCalculatorService calculator = new PixLimitCalculatorService();

    @Test
    void classificaAsQuatroFronteirasDaJanelaNoturna() {
        assertAll(
                () -> assertFalse(calculator.isNightPeriod(
                        OffsetDateTime.parse("2026-12-07T19:59:59-03:00"))),
                () -> assertTrue(calculator.isNightPeriod(
                        OffsetDateTime.parse("2026-12-07T20:00:00-03:00"))),
                () -> assertTrue(calculator.isNightPeriod(
                        OffsetDateTime.parse("2026-12-08T05:59:59-03:00"))),
                () -> assertFalse(calculator.isNightPeriod(
                        OffsetDateTime.parse("2026-12-08T06:00:00-03:00"))));
    }

    @Test
    void avaliaInstantesEquivalentesDeAcordoComOFusoConfigurado() {
        OffsetDateTime instanteUtc = OffsetDateTime.parse("2026-12-07T23:00:00Z");
        OffsetDateTime instanteSaoPaulo =
                OffsetDateTime.parse("2026-12-07T20:00:00-03:00");

        assertEquals(
                calculator.isNightPeriod(instanteSaoPaulo),
                calculator.isNightPeriod(instanteUtc));
        assertTrue(calculator.isNightPeriod(instanteUtc));
    }

    @Test
    void aceitaValorExatoDoSaldoDisponivelECalculaSaldosRestantes() {
        PixLimitCalculatorService.LimitDecision decisao = calculator.calcular(
                new BigDecimal("100.00"),
                new BigDecimal("19900.00"),
                new BigDecimal("900.00"),
                OffsetDateTime.parse("2026-12-07T20:00:00-03:00"));

        assertAll(
                () -> assertTrue(decisao.approved()),
                () -> assertEquals(PixLimitCalculatorService.LimitReason.APPROVED,
                        decisao.reason()),
                () -> assertEquals(new BigDecimal("0.00"), decisao.remainingDaily()),
                () -> assertEquals(new BigDecimal("0.00"), decisao.remainingNight()));
    }

    @Test
    void retornaPrimeiroOLimiteDiarioQuandoAmbosOsLimitesSaoExcedidos() {
        PixLimitCalculatorService.LimitDecision decisao = calculator.calcular(
                new BigDecimal("101.00"),
                new BigDecimal("19900.00"),
                new BigDecimal("999.00"),
                OffsetDateTime.parse("2026-12-07T21:00:00-03:00"));

        assertFalse(decisao.approved());
        assertEquals(
                PixLimitCalculatorService.LimitReason.DAILY_LIMIT_EXCEEDED,
                decisao.reason());
        assertEquals(new BigDecimal("100.00"), decisao.remainingDaily());
        assertEquals(new BigDecimal("1.00"), decisao.remainingNight());
    }

    @Test
    void rejeitaSomenteOLimiteNoturnoQuandoLimiteDiarioPermiteOperacao() {
        PixLimitCalculatorService.LimitDecision decisao = calculator.calcular(
                new BigDecimal("1.01"),
                new BigDecimal("100.00"),
                new BigDecimal("999.00"),
                OffsetDateTime.parse("2026-12-07T21:00:00-03:00"));

        assertFalse(decisao.approved());
        assertEquals(
                PixLimitCalculatorService.LimitReason.NIGHT_LIMIT_EXCEEDED,
                decisao.reason());
        assertEquals(new BigDecimal("19900.00"), decisao.remainingDaily());
        assertEquals(new BigDecimal("1.00"), decisao.remainingNight());
    }

    @Test
    void naoAplicaLimiteNoturnoEmOperacaoDiurna() {
        PixLimitCalculatorService.LimitDecision decisao = calculator.calcular(
                new BigDecimal("10.00"),
                new BigDecimal("100.00"),
                new BigDecimal("1000.00"),
                OffsetDateTime.parse("2026-12-07T19:59:59-03:00"));

        assertTrue(decisao.approved());
        assertEquals(new BigDecimal("19890.00"), decisao.remainingDaily());
        assertEquals(new BigDecimal("0.00"), decisao.remainingNight());
    }

    @Test
    void agrupaAMadrugadaNaJanelaQueComecouNaNoiteAnterior() {
        assertEquals(
                OffsetDateTime.parse("2026-12-07T03:00:00-03:00")
                        .toLocalDate()
                        .minusDays(1),
                calculator.nightWindowDate(
                        OffsetDateTime.parse("2026-12-07T03:00:00-03:00")));
        assertEquals(
                OffsetDateTime.parse("2026-12-07T20:00:00-03:00").toLocalDate(),
                calculator.nightWindowDate(
                        OffsetDateTime.parse("2026-12-07T20:00:00-03:00")));
    }

    @Test
    void aplicaFusoCustomizadoAoDeterminarDataDaJanela() {
        PixLimitCalculatorService utcCalculator = new PixLimitCalculatorService(
                new BigDecimal("20000.00"),
                new BigDecimal("1000.00"),
                ZoneId.of("UTC"));
        OffsetDateTime instante = OffsetDateTime.parse("2026-12-07T02:00:00Z");

        assertTrue(utcCalculator.isNightPeriod(instante));
        assertEquals(
                OffsetDateTime.parse("2026-12-07T02:00:00Z")
                        .toLocalDate()
                        .minusDays(1),
                utcCalculator.nightWindowDate(instante));
    }

    @Test
    void rejeitaInstanteAusenteNasOperacoesDePeriodo() {
        assertAll(
                () -> assertThrows(NullPointerException.class,
                        () -> calculator.isNightPeriod(null)),
                () -> assertThrows(NullPointerException.class,
                        () -> calculator.nightWindowDate(null)));
    }

    @Test
    void rejeitaTotaisUtilizadosNegativosEValoresComPrecisaoExcessiva() {
        OffsetDateTime instante = OffsetDateTime.parse("2026-12-07T12:00:00-03:00");

        assertAll(
                () -> assertThrows(IllegalArgumentException.class,
                        () -> calculator.calcular(
                                BigDecimal.ONE,
                                new BigDecimal("-0.01"),
                                BigDecimal.ZERO,
                                instante)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> calculator.calcular(
                                BigDecimal.ONE,
                                BigDecimal.ZERO,
                                new BigDecimal("-0.01"),
                                instante)),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> calculator.calcular(
                                new BigDecimal("1.001"),
                                BigDecimal.ZERO,
                                BigDecimal.ZERO,
                                instante)));
    }

    @Test
    void rejeitaLimitesConfiguradosNulosOuNaoPositivos() {
        assertAll(
                () -> assertThrows(IllegalArgumentException.class,
                        () -> new PixLimitCalculatorService(
                                null, new BigDecimal("1000.00"), ZoneId.of("UTC"))),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> new PixLimitCalculatorService(
                                BigDecimal.ZERO, new BigDecimal("1000.00"), ZoneId.of("UTC"))),
                () -> assertThrows(IllegalArgumentException.class,
                        () -> new PixLimitCalculatorService(
                                new BigDecimal("20000.00"), BigDecimal.ZERO, ZoneId.of("UTC"))));
    }
}

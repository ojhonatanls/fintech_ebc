// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.pix.engine;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Objects;

public class PixLimitCalculatorService {

    private static final BigDecimal LIMITE_DIARIO_PADRAO = new BigDecimal("20000.00");
    private static final BigDecimal LIMITE_NOTURNO_PADRAO = new BigDecimal("1000.00");
    private static final LocalTime INICIO_NOTURNO = LocalTime.of(20, 0);
    private static final LocalTime FIM_NOTURNO = LocalTime.of(6, 0);

    private final BigDecimal limiteDiario;
    private final BigDecimal limiteNoturno;
    private final ZoneId fusoHorario;

    public PixLimitCalculatorService() {
        this(LIMITE_DIARIO_PADRAO, LIMITE_NOTURNO_PADRAO, ZoneId.of("America/Sao_Paulo"));
    }

    public PixLimitCalculatorService(
            BigDecimal limiteDiario, BigDecimal limiteNoturno, ZoneId fusoHorario) {
        this.limiteDiario = validarLimite(limiteDiario, "limite diário");
        this.limiteNoturno = validarLimite(limiteNoturno, "limite noturno");
        this.fusoHorario = Objects.requireNonNull(fusoHorario, "O fuso horário é obrigatório.");
    }

    public LimitDecision calcular(
            BigDecimal valor,
            BigDecimal utilizadoNoDia,
            BigDecimal utilizadoNoPeriodoNoturno,
            OffsetDateTime instante) {
        BigDecimal valorPix = validarValor(valor, "O valor do PIX");
        BigDecimal totalDiario = validarValorOuZero(utilizadoNoDia, "O total diário utilizado");
        BigDecimal totalNoturno = validarValorOuZero(
                utilizadoNoPeriodoNoturno, "O total noturno utilizado");
        Objects.requireNonNull(instante, "O instante da operação é obrigatório.");

        BigDecimal restanteDiario = restante(limiteDiario, totalDiario);
        BigDecimal restanteNoturno = restante(limiteNoturno, totalNoturno);
        if (valorPix.compareTo(restanteDiario) > 0) {
            return new LimitDecision(false, LimitReason.DAILY_LIMIT_EXCEEDED,
                    restanteDiario, restanteNoturno);
        }

        boolean periodoNoturno = isNightPeriod(instante);
        if (periodoNoturno && valorPix.compareTo(restanteNoturno) > 0) {
            return new LimitDecision(false, LimitReason.NIGHT_LIMIT_EXCEEDED,
                    restanteDiario, restanteNoturno);
        }

        return new LimitDecision(true, LimitReason.APPROVED,
                restanteDiario.subtract(valorPix), periodoNoturno
                ? restanteNoturno.subtract(valorPix)
                : restanteNoturno);
    }

    public boolean isNightPeriod(OffsetDateTime instante) {
        Objects.requireNonNull(instante, "O instante da operação é obrigatório.");
        LocalTime horaLocal = instante.atZoneSameInstant(fusoHorario).toLocalTime();
        return horarioNoturno(horaLocal);
    }

    public LocalDate nightWindowDate(OffsetDateTime instante) {
        Objects.requireNonNull(instante, "O instante da operação é obrigatório.");
        ZonedDateTime horarioLocal = instante.atZoneSameInstant(fusoHorario);
        LocalDate dataLocal = horarioLocal.toLocalDate();
        return horarioLocal.toLocalTime().isBefore(FIM_NOTURNO)
                ? dataLocal.minusDays(1)
                : dataLocal;
    }

    private boolean horarioNoturno(LocalTime hora) {
        return !hora.isBefore(INICIO_NOTURNO) || hora.isBefore(FIM_NOTURNO);
    }

    private BigDecimal restante(BigDecimal limite, BigDecimal utilizado) {
        return limite.subtract(utilizado).max(BigDecimal.ZERO).setScale(2, RoundingMode.UNNECESSARY);
    }

    private BigDecimal validarLimite(BigDecimal limite, String nome) {
        BigDecimal valor = validarValor(limite, "O " + nome);
        if (valor.signum() <= 0) {
            throw new IllegalArgumentException("O " + nome + " deve ser positivo.");
        }
        return valor;
    }

    private BigDecimal validarValorOuZero(BigDecimal valor, String nome) {
        BigDecimal validado = validarValor(valor, nome);
        if (validado.signum() < 0) {
            throw new IllegalArgumentException(nome + " não pode ser negativo.");
        }
        return validado;
    }

    private BigDecimal validarValor(BigDecimal valor, String nome) {
        if (valor == null) {
            throw new IllegalArgumentException(nome + " deve ser informado.");
        }
        if (valor.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException(nome + " deve ter no máximo duas casas decimais.");
        }
        return valor.setScale(2, RoundingMode.UNNECESSARY);
    }

    public enum LimitReason {
        APPROVED,
        DAILY_LIMIT_EXCEEDED,
        NIGHT_LIMIT_EXCEEDED
    }

    public record LimitDecision(
            boolean approved,
            LimitReason reason,
            BigDecimal remainingDaily,
            BigDecimal remainingNight) {
    }
}

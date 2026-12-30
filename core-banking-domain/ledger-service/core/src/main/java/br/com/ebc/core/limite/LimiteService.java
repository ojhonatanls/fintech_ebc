// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.limite;

import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.pix.engine.PixLimitCalculatorService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

@Service
public class LimiteService {

    private static final ZoneId FUSO_PIX = ZoneId.of("America/Sao_Paulo");

    @Autowired
    private LimiteDiarioRepository repo;

    @Autowired
    private LimiteNoturnoPixRepository limiteNoturnoRepository;

    @Autowired
    private LimitePixConfiguracaoService limitePixConfiguracaoService;

    private Clock clock = Clock.system(FUSO_PIX);

    @Transactional
    public void consumir(Long contaId, BigDecimal valor) {
        LocalDate hoje = LocalDate.now(clock);
        LimiteDiario l = repo.findByContaIdAndData(contaId, hoje);

        if (l == null) {
            l = new LimiteDiario();
            l.setContaId(contaId);
            l.setData(hoje);
            l.setTotal(BigDecimal.ZERO);
        }

        BigDecimal novo = l.getTotal().add(valor);
        if (novo.compareTo(LimitePixConfiguracaoService.LIMITE_DIARIO_PADRAO) > 0) {
            throw new BusinessException("Limite diario excedido");
        }

        l.setTotal(novo);
        repo.save(l);
    }

    @Transactional
    public void consumirPix(Long contaId, BigDecimal valor) {
        PixLimitEvaluation avaliacao = avaliarPixInterno(
                contaId, valor, OffsetDateTime.now(clock));
        if (!avaliacao.decisao().approved()) {
            if (avaliacao.decisao().reason()
                    == PixLimitCalculatorService.LimitReason.DAILY_LIMIT_EXCEEDED) {
                throw new BusinessException("Limite diario PIX excedido.");
            }
            throw new BusinessException("Limite noturno PIX excedido.");
        }

        avaliacao.limiteDiario().setTotal(
                avaliacao.totalDiario().add(avaliacao.valorMonetario()));
        repo.save(avaliacao.limiteDiario());
        if (avaliacao.periodoNoturno()) {
            avaliacao.limiteNoturno().setTotal(
                    avaliacao.totalNoturno().add(avaliacao.valorMonetario()));
            limiteNoturnoRepository.save(avaliacao.limiteNoturno());
        }
    }

    @Transactional
    public LimitePixAvaliacaoResponse avaliarPix(
            Long contaId,
            String emailTitular,
            BigDecimal valor) {
        limitePixConfiguracaoService.validarTitular(emailTitular, contaId);
        PixLimitEvaluation avaliacao = avaliarPixInterno(
                contaId, valor, OffsetDateTime.now(clock));
        return new LimitePixAvaliacaoResponse(
                avaliacao.decisao().approved(),
                avaliacao.decisao().reason(),
                avaliacao.decisao().remainingDaily(),
                avaliacao.decisao().remainingNight(),
                avaliacao.periodoNoturno());
    }

    private PixLimitEvaluation avaliarPixInterno(
            Long contaId,
            BigDecimal valor,
            OffsetDateTime instante) {
        if (contaId == null || contaId <= 0) {
            throw new BusinessException("Conta PIX invalida para consumo de limite.");
        }
        if (valor == null || valor.signum() <= 0
                || valor.stripTrailingZeros().scale() > 2) {
            throw new BusinessException("Valor PIX invalido para consumo de limite.");
        }

        LocalDate dataLocal = instante.atZoneSameInstant(FUSO_PIX).toLocalDate();
        LimiteDiario limiteDiario = repo.findByContaIdAndData(contaId, dataLocal);
        if (limiteDiario == null) {
            limiteDiario = novoLimiteDiario(contaId, dataLocal);
        }
        BigDecimal totalDiario = limiteDiario.getTotal() == null
                ? BigDecimal.ZERO.setScale(2)
                : limiteDiario.getTotal();

        LimitePixConfiguracaoService.LimitesAtivos limites =
                limitePixConfiguracaoService.obterLimitesAtivos(
                        contaId, LocalDateTime.now(clock));
        PixLimitCalculatorService calculadora = new PixLimitCalculatorService(
                limites.diario(), limites.noturno(), FUSO_PIX);
        boolean periodoNoturno = calculadora.isNightPeriod(instante);
        LimiteNoturnoPix limiteNoturno = null;
        BigDecimal totalNoturno = BigDecimal.ZERO.setScale(2);
        if (periodoNoturno) {
            LocalDate dataJanela = calculadora.nightWindowDate(instante);
            limiteNoturno = limiteNoturnoRepository
                    .findByContaIdAndDataJanela(contaId, dataJanela);
            if (limiteNoturno == null) {
                limiteNoturno = novoLimiteNoturno(contaId, dataJanela);
            }
            if (limiteNoturno.getTotal() != null) {
                totalNoturno = limiteNoturno.getTotal();
            }
        }

        PixLimitCalculatorService.LimitDecision decisao = calculadora.calcular(
                valor,
                totalDiario,
                totalNoturno,
                instante);
        return new PixLimitEvaluation(
                decisao,
                periodoNoturno,
                limiteDiario,
                totalDiario,
                limiteNoturno,
                totalNoturno,
                valor.setScale(2, RoundingMode.UNNECESSARY));
    }

    public BigDecimal restante(Long contaId) {
        LimiteDiario l = repo.findByContaIdAndData(contaId, LocalDate.now(clock));
        if (l == null) {
            return LimitePixConfiguracaoService.LIMITE_DIARIO_PADRAO;
        }
        return LimitePixConfiguracaoService.LIMITE_DIARIO_PADRAO.subtract(l.getTotal());
    }

    public BigDecimal restante(Long contaId, String emailTitular) {
        limitePixConfiguracaoService.validarTitular(emailTitular, contaId);
        LimitePixConfiguracaoService.LimitesAtivos limites =
                limitePixConfiguracaoService.obterLimitesAtivos(
                        contaId, LocalDateTime.now(clock));
        LimiteDiario limite = repo.findByContaIdAndData(contaId, LocalDate.now(clock));
        BigDecimal utilizado = limite == null || limite.getTotal() == null
                ? BigDecimal.ZERO
                : limite.getTotal();
        return limites.diario().subtract(utilizado).max(BigDecimal.ZERO);
    }

    void setClock(Clock clock) {
        this.clock = clock;
    }

    private LimiteDiario novoLimiteDiario(Long contaId, LocalDate data) {
        LimiteDiario limite = new LimiteDiario();
        limite.setContaId(contaId);
        limite.setData(data);
        limite.setTotal(BigDecimal.ZERO.setScale(2));
        return limite;
    }

    private LimiteNoturnoPix novoLimiteNoturno(Long contaId, LocalDate dataJanela) {
        LimiteNoturnoPix limite = new LimiteNoturnoPix();
        limite.setContaId(contaId);
        limite.setDataJanela(dataJanela);
        limite.setTotal(BigDecimal.ZERO.setScale(2));
        return limite;
    }

    private record PixLimitEvaluation(
            PixLimitCalculatorService.LimitDecision decisao,
            boolean periodoNoturno,
            LimiteDiario limiteDiario,
            BigDecimal totalDiario,
            LimiteNoturnoPix limiteNoturno,
            BigDecimal totalNoturno,
            BigDecimal valorMonetario) {
    }
}

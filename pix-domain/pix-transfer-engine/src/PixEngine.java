// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.pix.engine;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import br.com.ebc.pix.spi.SpiConnector;

/**
 * Motor de Orquestração do PIX.
 * Responsável por validar chaves, comunicar-se com o DICT do Banco Central
 * e gerenciar o fluxo SPI (Sistema de Pagamentos Instantâneos).
 */
@Service
public class PixEngine {

    private static final BigDecimal LIMITE_NOTURNO = new BigDecimal("1000.00");
    private static final LocalTime INICIO_HORARIO_NOTURNO = LocalTime.of(20, 0);
    private static final LocalTime FIM_HORARIO_NOTURNO = LocalTime.of(6, 0);
    private static final ZoneId FUSO_PIX = ZoneId.of("America/Sao_Paulo");

    private final PixKeyLookup pixKeyLookup;
    private final SpiConnector spiConnector;
    private final Clock clock;

    @Autowired
    public PixEngine(PixKeyLookup pixKeyLookup, SpiConnector spiConnector) {
        this(pixKeyLookup, spiConnector, Clock.system(FUSO_PIX));
    }

    public PixEngine(PixKeyLookup pixKeyLookup) {
        this(pixKeyLookup, new SpiConnector(), Clock.system(FUSO_PIX));
    }

    PixEngine(PixKeyLookup pixKeyLookup, SpiConnector spiConnector, Clock clock) {
        this.pixKeyLookup = pixKeyLookup;
        this.spiConnector = spiConnector;
        this.clock = clock;
    }

    public PixResponse processarPix(PixRequest request) {
        validateRequest(request);
        return processar(request, UUID.randomUUID().toString());
    }

    public PixResponse processarPix(PixRequest request, UUID chaveIdempotencia) {
        validateRequest(request);
        validateIdempotencyKey(chaveIdempotencia);
        return processar(request, chaveIdempotencia.toString());
    }

    private PixResponse processar(PixRequest request, String endToEndId) {
        checkNightTimeLimits(request.getValor());
        String ownerId = pixKeyLookup.buscarTitularDaChave(request.getChavePix());
        if (ownerId == null || ownerId.isBlank()) {
            throw new IllegalStateException("Titular da chave PIX nao localizado");
        }

        String spiStatus = spiConnector.initiatePixTransfer(
                request.getValor(), endToEndId, ownerId);

        return new PixResponse(endToEndId, spiStatus, LocalDateTime.now(clock));
    }

    private void validateIdempotencyKey(UUID chaveIdempotencia) {
        if (chaveIdempotencia == null
                || (chaveIdempotencia.getMostSignificantBits() == 0L
                && chaveIdempotencia.getLeastSignificantBits() == 0L)) {
            throw new IllegalArgumentException(
                    "Idempotency-Key deve ser um UUID nao nulo.");
        }
    }

    private void validateRequest(PixRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Dados do PIX sao obrigatorios");
        }
        if (request.getValor() == null) {
            throw new IllegalArgumentException("Valor do PIX e obrigatorio");
        }
        if (request.getValor().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Valor do PIX deve ser positivo");
        }
        if (request.getValor().stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("Valor do PIX deve ter no maximo duas casas decimais");
        }
        if (request.getChavePix() == null || request.getChavePix().isBlank()) {
            throw new IllegalArgumentException("Chave PIX e obrigatoria");
        }
    }

    private void checkNightTimeLimits(BigDecimal valor) {
        LocalTime horaAgora = LocalTime.now(clock.withZone(FUSO_PIX));
        boolean horarioNoturno = !horaAgora.isBefore(INICIO_HORARIO_NOTURNO)
                || horaAgora.isBefore(FIM_HORARIO_NOTURNO);
        if (horarioNoturno) {
            if (valor.compareTo(LIMITE_NOTURNO) > 0) {
                throw new SecurityException("Valor excede o limite noturno do PIX de R$ 1.000,00");
            }
        }
    }
}

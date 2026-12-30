// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.pix.engine;

import br.com.ebc.pix.spi.SpiConnector;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PixBankingRulesTest {

    @Test
    void aprovaPixDiurnoDentroDoLimiteDiario() {
        PixLimitCalculatorService calculator = new PixLimitCalculatorService();

        PixLimitCalculatorService.LimitDecision decision = calculator.calcular(
                new BigDecimal("250.00"),
                new BigDecimal("1000.00"),
                BigDecimal.ZERO,
                OffsetDateTime.parse("2026-12-04T14:00:00-03:00"));

        assertTrue(decision.approved());
        assertEquals(PixLimitCalculatorService.LimitReason.APPROVED, decision.reason());
        assertEquals(new BigDecimal("18750.00"), decision.remainingDaily());
    }

    @Test
    void enviaDevolucaoMedValidaEPropagaReciboDoCanal() {
        PixMedRefundProcessor processor = new PixMedRefundProcessor();
        Instant receivedAt = Instant.parse("2026-12-04T12:00:00Z");
        PixMedRefundProcessor.RefundRequest request = new PixMedRefundProcessor.RefundRequest(
                "E12345678901234567890123456789012",
                "MED-2026-0042",
                new BigDecimal("500.00"),
                new BigDecimal("100.00"),
                new BigDecimal("150.00"),
                PixMedRefundProcessor.RefundReason.FRAUD,
                receivedAt);

        PixMedRefundProcessor.RefundReceipt receipt = processor.process(request, command -> {
            assertEquals("E12345678901234567890123456789012", command.originalEndToEndId());
            assertEquals(new BigDecimal("150.00"), command.amount());
            assertEquals(PixMedRefundProcessor.RefundReason.FRAUD, command.reason());
            return new PixMedRefundProcessor.RefundReceipt(
                    command.refundId(), command.amount(),
                    PixMedRefundProcessor.RefundStatus.PROCESSING, "PROTO-42");
        });

        assertEquals("MED-2026-0042", receipt.refundId());
        assertEquals(PixMedRefundProcessor.RefundStatus.PROCESSING, receipt.status());
        assertEquals("PROTO-42", receipt.protocol());
    }

    @Test
    void usaChaveDeIdempotenciaComoIdentidadeEstavelNoSpi() {
        AtomicInteger chamadasSpi = new AtomicInteger();
        AtomicReference<String> identificadorSpi = new AtomicReference<>();
        PixKeyLookup keyLookup = chave -> "DICT-OWNER-001";
        SpiConnector spiConnector = new SpiConnector() {
            @Override
            public String initiatePixTransfer(
                    BigDecimal amount,
                    String endToEndId,
                    String dictOwnerId) {
                chamadasSpi.incrementAndGet();
                identificadorSpi.set(endToEndId);
                return super.initiatePixTransfer(amount, endToEndId, dictOwnerId);
            }
        };
        PixEngine engine = new PixEngine(
                keyLookup,
                spiConnector,
                Clock.fixed(
                        Instant.parse("2026-12-04T15:00:00Z"),
                        ZoneId.of("America/Sao_Paulo")));
        PixRequest request = new PixRequest();
        request.setChavePix("destino@ebc.com");
        request.setValor(new BigDecimal("250.00"));
        UUID chave = UUID.fromString("4b9f4f3a-3bd0-4ec2-b33e-88c820d74591");

        PixResponse primeira = engine.processarPix(request, chave);
        PixResponse repetida = engine.processarPix(request, chave);

        assertEquals(chave.toString(), primeira.getEndToEndId());
        assertEquals(primeira.getEndToEndId(), repetida.getEndToEndId());
        assertEquals(primeira.getStatus(), repetida.getStatus());
        assertEquals(primeira.getEndToEndId(), identificadorSpi.get());
        assertEquals(2, chamadasSpi.get());
    }

    @Test
    void rejeitaChaveIdempotenteAusenteOuNulaAntesDeConsultarDict() {
        AtomicInteger consultasDict = new AtomicInteger();
        PixEngine engine = new PixEngine(
                chave -> {
                    consultasDict.incrementAndGet();
                    return "DICT-OWNER-001";
                },
                new SpiConnector(),
                Clock.fixed(
                        Instant.parse("2026-12-04T15:00:00Z"),
                        ZoneId.of("America/Sao_Paulo")));
        PixRequest request = new PixRequest();
        request.setChavePix("destino@ebc.com");
        request.setValor(new BigDecimal("250.00"));

        assertThrows(IllegalArgumentException.class,
                () -> engine.processarPix(request, null));
        assertThrows(IllegalArgumentException.class,
                () -> engine.processarPix(request, new UUID(0L, 0L)));

        assertEquals(0, consultasDict.get());
    }
}

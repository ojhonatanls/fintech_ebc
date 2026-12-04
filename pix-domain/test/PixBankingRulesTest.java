package br.com.ebc.pix.engine;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
}

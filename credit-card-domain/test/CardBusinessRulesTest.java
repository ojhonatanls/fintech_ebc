// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.credit;

import br.com.ebc.credit.fatura.InvoiceClosingCalculatorService;
import br.com.ebc.credit.limit.CardLimitEvaluatorService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class CardBusinessRulesTest {

    @Test
    void fechaFaturaCalculandoPagamentoMinimoRotativoEJuros() {
        InvoiceClosingCalculatorService calculator = new InvoiceClosingCalculatorService();

        InvoiceClosingCalculatorService.InvoiceClosing closing = calculator.calculate(
                new InvoiceClosingCalculatorService.InvoiceInput(
                        new BigDecimal("1000.00"),
                        new BigDecimal("200.00"),
                        new BigDecimal("300.00"),
                        new BigDecimal("0.10")));

        assertEquals(new BigDecimal("1200.00"), closing.totalDue());
        assertEquals(new BigDecimal("240.00"), closing.minimumDue());
        assertEquals(new BigDecimal("300.00"), closing.paymentApplied());
        assertEquals(new BigDecimal("900.00"), closing.revolvingBalance());
        assertEquals(new BigDecimal("90.00"), closing.revolvingInterest());
        assertEquals(new BigDecimal("990.00"), closing.nextInvoiceBalance());
    }

    @Test
    void aprovaAumentoDeLimiteDentroDaCapacidadeDeRenda() {
        CardLimitEvaluatorService evaluator = new CardLimitEvaluatorService();

        CardLimitEvaluatorService.LimitEvaluation result = evaluator.evaluate(
                new CardLimitEvaluatorService.LimitRequest(
                        "card-902",
                        new BigDecimal("5000.00"),
                        new BigDecimal("12000.00"),
                        new BigDecimal("5000.00"),
                        820,
                        new BigDecimal("0.35"),
                        0,
                        true,
                        false,
                        false));

        assertEquals(CardLimitEvaluatorService.Decision.INCREASE_APPROVED, result.decision());
        assertEquals(new BigDecimal("12000.00"), result.resultingLimit());
        assertFalse(result.blockCard());
        assertEquals(CardLimitEvaluatorService.Reason.RISK_CRITERIA_MET, result.reason());
    }
}

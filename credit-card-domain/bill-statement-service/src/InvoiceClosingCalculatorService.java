// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.credit.fatura;

import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

@Service
public class InvoiceClosingCalculatorService {

    private static final BigDecimal MINIMUM_PAYMENT_RATE = new BigDecimal("0.20");
    private static final BigDecimal MINIMUM_PAYMENT_FLOOR = new BigDecimal("30.00");

    public InvoiceClosing calculate(InvoiceInput input) {
        Objects.requireNonNull(input, "Os dados de fechamento da fatura devem ser informados.");

        BigDecimal purchases = nonNegativeMoney(input.purchases(), "As compras");
        BigDecimal previousBalance = nonNegativeMoney(input.previousBalance(), "O saldo anterior");
        BigDecimal payments = nonNegativeMoney(input.paymentsReceived(), "Os pagamentos recebidos");
        BigDecimal monthlyInterestRate = validateRate(input.monthlyInterestRate());

        BigDecimal totalDue = purchases.add(previousBalance).setScale(2, RoundingMode.HALF_UP);
        BigDecimal minimumDue = totalDue.multiply(MINIMUM_PAYMENT_RATE)
                .setScale(2, RoundingMode.HALF_UP)
                .max(MINIMUM_PAYMENT_FLOOR)
                .min(totalDue);
        BigDecimal paymentApplied = payments.min(totalDue).setScale(2, RoundingMode.HALF_UP);
        BigDecimal revolvingBalance = totalDue.subtract(paymentApplied)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal revolvingInterest = revolvingBalance.multiply(monthlyInterestRate)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal nextInvoiceBalance = revolvingBalance.add(revolvingInterest)
                .setScale(2, RoundingMode.HALF_UP);

        return new InvoiceClosing(
                totalDue,
                minimumDue,
                paymentApplied,
                revolvingBalance,
                revolvingInterest,
                nextInvoiceBalance);
    }

    private BigDecimal nonNegativeMoney(BigDecimal value, String field) {
        BigDecimal amount = monetaryValue(value, field);
        if (amount.signum() < 0) {
            throw new IllegalArgumentException(field + " não podem ser negativos.");
        }
        return amount;
    }

    private BigDecimal monetaryValue(BigDecimal value, String field) {
        if (value == null) {
            throw new IllegalArgumentException(field + " devem ser informados.");
        }
        if (value.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException(field + " devem ter no máximo duas casas decimais.");
        }
        return value.setScale(2, RoundingMode.UNNECESSARY);
    }

    private BigDecimal validateRate(BigDecimal rate) {
        if (rate == null || rate.signum() < 0 || rate.compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("A taxa mensal deve estar entre zero e um.");
        }
        return rate;
    }

    public record InvoiceInput(
            BigDecimal purchases,
            BigDecimal previousBalance,
            BigDecimal paymentsReceived,
            BigDecimal monthlyInterestRate) {
    }

    public record InvoiceClosing(
            BigDecimal totalDue,
            BigDecimal minimumDue,
            BigDecimal paymentApplied,
            BigDecimal revolvingBalance,
            BigDecimal revolvingInterest,
            BigDecimal nextInvoiceBalance) {
    }
}

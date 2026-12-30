// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.credit.fatura;

import java.math.BigDecimal;
import org.springframework.stereotype.Service;

@Service
public class FaturaService {
    public BigDecimal calculateMinimumPayment(BigDecimal totalBill) {
        // Regra do Bacen: 20% da fatura ou valor fixo
        return totalBill.multiply(new BigDecimal("0.20"));
    }

    public BigDecimal calculateRemainingBalance(BigDecimal totalBill, BigDecimal amountPaid) {
        return totalBill.subtract(amountPaid).max(BigDecimal.ZERO);
    }
}

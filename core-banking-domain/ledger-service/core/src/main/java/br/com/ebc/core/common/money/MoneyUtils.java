// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.common.money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.util.Locale;

public class MoneyUtils {
    
    private static final Locale BRAZIL = new Locale("pt", "BR");

    public static String format(BigDecimal value) {
        return NumberFormat.getCurrencyInstance(BRAZIL).format(value);
    }

    public static BigDecimal parse(String value) {
        try {
            return new BigDecimal(value.replace("R$", "").replace(".", "").replace(",", ".").trim());
        } catch (Exception e) {
            return BigDecimal.ZERO;
        }
    }

    public static BigDecimal applyTax(BigDecimal base, BigDecimal taxRate) {
        return base.multiply(taxRate).setScale(2, RoundingMode.HALF_UP);
    }
}

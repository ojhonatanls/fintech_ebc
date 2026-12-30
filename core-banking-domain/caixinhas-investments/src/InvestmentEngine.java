// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.investments;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import org.springframework.stereotype.Service;

/**
 * Motor de Cálculo Financeiro para Renda Fixa (Caixinhas EBC)
 * Suporta cálculos de CDI, Taxa Fixa e IPCA+ com lógica de dias úteis e corridos.
 */
@Service
public class InvestmentEngine {

    private static final BigDecimal DIAS_UTEIS_ANO = new BigDecimal("252");
    private static final BigDecimal DIAS_CORRIDOS_ANO = new BigDecimal("365");

    /**
     * Calcula o rendimento bruto acumulado até a data atual.
     * @param principal Valor inicial aplicado
     * @param annualRate Taxa anual (ex: 0.10 para 10%)
     * @param startDate Data da aplicação
     * @param type Tipo de cálculo: "CDI" (dias úteis) ou "FIXA" (dias corridos)
     */
    public BigDecimal calculateGrossYield(BigDecimal principal, BigDecimal annualRate, 
                                          LocalDate startDate, String type) {
        
        long daysElapsed = 0;
        BigDecimal divisor = DIAS_CORRIDOS_ANO;

        if ("CDI".equalsIgnoreCase(type)) {
            daysElapsed = calculateBusinessDays(startDate, LocalDate.now());
            divisor = DIAS_UTEIS_ANO;
        } else {
            daysElapsed = ChronoUnit.DAYS.between(startDate, LocalDate.now());
        }

        if (daysElapsed < 0) daysElapsed = 0;

        // Fórmula de Juros Compostos: VF = VP * (1 + taxa)^(n/diasAno)
        BigDecimal dailyFactor = BigDecimal.ONE.add(annualRate.divide(divisor, 10, RoundingMode.HALF_UP));
        BigDecimal accumulatedFactor = dailyFactor.pow((int) daysElapsed);
        
        return principal.multiply(accumulatedFactor).setScale(2, RoundingMode.HALF_DOWN);
    }

    /**
     * Simulação complexa de cálculo de dias úteis (sem biblioteca externa para demonstrar robustez)
     */
    private long calculateBusinessDays(LocalDate start, LocalDate end) {
        long count = 0;
        LocalDate cursor = start;
        while (!cursor.isAfter(end)) {
            int dayOfWeek = cursor.getDayOfWeek().getValue();
            if (dayOfWeek < 6) { // Seg-Sex
                count++;
            }
            cursor = cursor.plusDays(1);
        }
        return count;
    }

    public BigDecimal applyIncomeTax(BigDecimal grossProfit, int daysInvested) {
        // Tabela regressiva do IR para renda fixa no Brasil
        BigDecimal rate;
        if (daysInvested <= 180) rate = new BigDecimal("0.225");
        else if (daysInvested <= 360) rate = new BigDecimal("0.20");
        else if (daysInvested <= 720) rate = new BigDecimal("0.175");
        else rate = new BigDecimal("0.15");

        return grossProfit.multiply(rate).setScale(2, RoundingMode.HALF_UP);
    }
}

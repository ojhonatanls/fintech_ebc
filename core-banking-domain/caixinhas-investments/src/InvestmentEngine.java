package br.com.ebc.investments;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

public class InvestmentEngine {

    public BigDecimal calculateYield(BigDecimal principal, BigDecimal annualRate, LocalDate startDate) {
        long days = ChronoUnit.DAYS.between(startDate, LocalDate.now());
        if (days < 0) days = 0;
        
        // Cálculo de rendimento CDI diário simplificado
        BigDecimal dailyRate = annualRate.divide(new BigDecimal("252"), 10, RoundingMode.HALF_UP);
        BigDecimal factor = BigDecimal.ONE.add(dailyRate).pow((int) days);
        
        return principal.multiply(factor).setScale(2, RoundingMode.HALF_UP);
    }
}

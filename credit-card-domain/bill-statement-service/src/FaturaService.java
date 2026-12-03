package br.com.ebc.credit.fatura;

public class FaturaService {
    public BigDecimal calculateMinimumPayment(BigDecimal totalBill) {
        // Regra do Bacen: 20% da fatura ou valor fixo
        return totalBill.multiply(new BigDecimal("0.20"));
    }
}

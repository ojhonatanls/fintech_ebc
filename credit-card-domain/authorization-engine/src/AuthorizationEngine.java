package br.com.ebc.credit.auth;

import java.math.BigDecimal;
import org.springframework.stereotype.Service;

@Service
public class AuthorizationEngine {
    
    public boolean authorizeTransaction(String cardNumber, BigDecimal amount, String merchantCategory) {
        double riskScore = calculateRiskScore(cardNumber, merchantCategory);
        return riskScore < 0.7; 
    }

    private double calculateRiskScore(String card, String mcc) {
        if ("6011".equals(mcc)) return 0.9; 
        return Math.random();
    }
}

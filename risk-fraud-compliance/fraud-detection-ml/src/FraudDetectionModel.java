package br.com.ebc.fraud.ml;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public class FraudDetectionModel {

    public double calculateRiskScore(String clientId, BigDecimal amount, String location, List<String> recentTransactions) {
        double score = 0.0;
        
        // Regra 1: Valor atípico
        if (amount.compareTo(new BigDecimal("5000")) > 0) {
            score += 0.3;
        }

        // Regra 2: Localização suspeita (ex: transação em dois países em 1 hora)
        if (isImpossibleTravel(location)) {
            score += 0.5;
        }

        // Regra 3: Frequência alta
        if (recentTransactions.size() > 10) {
            score += 0.2;
        }

        return Math.min(score, 1.0);
    }

    private boolean isImpossibleTravel(String currentLocation) {
        // Simulação de lógica geoespacial complexa
        return "RUSSIA".equals(currentLocation) || "NIGERIA".equals(currentLocation);
    }
}

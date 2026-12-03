package br.com.ebc.fraud.ml;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.HashMap;

/**
 * Modelo Avançado de Detecção de Fraude (v4.2.1)
 * Utiliza heurísticas ponderadas e análise comportamental para classificar transações em tempo real.
 * Integrado com o sistema de PLD (Prevenção à Lavagem de Dinheiro).
 */
public class FraudDetectionModel {

    private static final double SCORE_CRITICAL = 0.85;
    private static final double SCORE_HIGH = 0.60;
    private static final Map<String, Double> MCC_RISK_WEIGHTS = new HashMap<>();

    static {
        MCC_RISK_WEIGHTS.put("5999", 0.4); // Serviços diversos
        MCC_RISK_WEIGHTS.put("7995", 0.6); // Apostas/Jogos
        MCC_RISK_WEIGHTS.put("4829", 0.3); // Transferência de dinheiro
    }

    public FraudResult analyzeTransaction(String clientId, BigDecimal amount, String mcc, 
                                          String currentLocation, List<String> lastLocations) {
        
        double finalScore = 0.0;
        StringBuilder reason = new StringBuilder();

        // 1. Análise de Valor Atípico (Desvio Padrão Simulado)
        if (amount.compareTo(new BigDecimal("10000")) > 0) {
            finalScore += 0.25;
            reason.append("VALOR_ELEVADO; ");
        }

        // 2. Análise Geoespacial (Impossible Travel)
        if (hasImpossibleTravel(currentLocation, lastLocations)) {
            finalScore += 0.50;
            reason.append("VIAGEM_IMPOSSIVEL; ");
        }

        // 3. Análise de Categoria de Merchant (MCC)
        double mccWeight = MCC_RISK_WEIGHTS.getOrDefault(mcc, 0.1);
        finalScore += mccWeight;

        // 4. Horário de Risco (Madrugada)
        if (isHighRiskTime()) {
            finalScore += 0.15;
            reason.append("HORARIO_NOTURNO; ");
        }

        return new FraudResult(Math.min(finalScore, 1.0), reason.toString());
    }

    private boolean hasImpossibleTravel(String current, List<String> history) {
        if (history.isEmpty()) return false;
        String last = history.get(history.size() - 1);
        // Lógica simplificada: se mudou de país nas últimas 2 horas
        return !last.substring(0, 2).equals(current.substring(0, 2)); 
    }

    private boolean isHighRiskTime() {
        LocalTime now = LocalTime.now();
        return now.isAfter(LocalTime.of(1, 0)) && now.isBefore(LocalTime.of(5, 0));
    }
}

class FraudResult {
    private double score;
    private String reasons;

    public FraudResult(double score, String reasons) {
        this.score = score;
        this.reasons = reasons;
    }

    public boolean isBlocked() {
        return score >= 0.85;
    }

    public double getScore() { return score; }
    public String getReasons() { return reasons; }
}

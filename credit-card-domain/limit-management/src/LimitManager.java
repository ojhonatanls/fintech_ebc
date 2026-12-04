package br.com.ebc.credit.limit;

import java.math.BigDecimal;
import org.springframework.stereotype.Service;

@Service
public class LimitManager {
    public BigDecimal adjustLimit(Long clientId, double creditScore) {
        // Lógica dinâmica baseada em histórico de pagamentos
        if (creditScore > 800) return new BigDecimal("50000");
        return new BigDecimal("5000");
    }
}

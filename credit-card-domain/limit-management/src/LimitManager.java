// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.credit.limit;

import java.math.BigDecimal;
import org.springframework.stereotype.Service;

@Service
public class LimitManager {

    private static final BigDecimal LIMITE_CLIENTE_PONTUAL = new BigDecimal("50000.00");
    private static final BigDecimal LIMITE_PADRAO = new BigDecimal("5000.00");
    private static final double SCORE_MINIMO = 0.0;
    private static final double SCORE_MAXIMO = 1000.0;

    public BigDecimal adjustLimit(Long clientId, double creditScore) {
        if (clientId == null || clientId <= 0) {
            throw new IllegalArgumentException("Identificador do cliente invalido");
        }
        if (!Double.isFinite(creditScore)
                || creditScore < SCORE_MINIMO
                || creditScore > SCORE_MAXIMO) {
            throw new IllegalArgumentException("Score de credito fora da faixa permitida");
        }
        return creditScore > 800 ? LIMITE_CLIENTE_PONTUAL : LIMITE_PADRAO;
    }
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.credit.auth;

import java.math.BigDecimal;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

@Service
public class AuthorizationEngine {

    private static final BigDecimal LIMIAR_RISCO = new BigDecimal("0.70");
    private static final BigDecimal RISCO_BASE = new BigDecimal("0.10");
    private static final BigDecimal RISCO_VALOR_ELEVADO = new BigDecimal("0.75");
    private static final BigDecimal LIMITE_VALOR_ELEVADO = new BigDecimal("10000.00");
    private static final Pattern CODIGO_MCC = Pattern.compile("\\d{4}");

    public boolean authorizeTransaction(String cardToken, BigDecimal amount, String merchantCategory) {
        return avaliarTransacao(cardToken, amount, merchantCategory).autorizada();
    }

    public AuthorizationDecision avaliarTransacao(
            String cardToken, BigDecimal amount, String merchantCategory) {
        if (cardToken == null || cardToken.isBlank()) {
            return new AuthorizationDecision(false, BigDecimal.ONE, "TOKEN_CARTAO_OBRIGATORIO");
        }
        if (amount == null || amount.signum() <= 0) {
            return new AuthorizationDecision(false, BigDecimal.ONE, "VALOR_INVALIDO");
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            return new AuthorizationDecision(false, BigDecimal.ONE, "VALOR_FORA_DA_PRECISAO_MONETARIA");
        }
        if (merchantCategory == null || !CODIGO_MCC.matcher(merchantCategory).matches()) {
            return new AuthorizationDecision(false, BigDecimal.ONE, "CATEGORIA_MCC_INVALIDA");
        }
        if ("6011".equals(merchantCategory)) {
            return new AuthorizationDecision(false, new BigDecimal("0.90"), "SAQUE_EM_ATM");
        }

        BigDecimal risco = amount.compareTo(LIMITE_VALOR_ELEVADO) > 0
                ? RISCO_VALOR_ELEVADO
                : RISCO_BASE;
        boolean autorizada = risco.compareTo(LIMIAR_RISCO) < 0;
        String motivo = autorizada ? "ANALISE_AUTOMATICA_APROVADA" : "VALOR_EXIGE_ANALISE_ADICIONAL";
        return new AuthorizationDecision(autorizada, risco, motivo);
    }
}

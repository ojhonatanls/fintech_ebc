package br.com.ebc.credit.auth;

import java.math.BigDecimal;

public record AuthorizationDecision(boolean autorizada, BigDecimal scoreRisco, String motivo) {
}

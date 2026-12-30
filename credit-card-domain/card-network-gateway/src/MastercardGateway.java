// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.credit.network;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

public class MastercardGateway {

    private final AuthorizationTransport transport;

    public MastercardGateway(AuthorizationTransport transport) {
        this.transport = Objects.requireNonNull(transport, "transport");
    }

    public AuthorizationResponse authorize(String cardToken, BigDecimal amount) {
        if (cardToken == null || cardToken.isBlank() || cardToken.length() > 128) {
            throw new IllegalArgumentException("Token do cartao invalido");
        }
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("Valor da autorizacao deve ser positivo");
        }

        BigDecimal valorMonetario;
        try {
            valorMonetario = amount.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("Valor da autorizacao deve ter duas casas decimais", exception);
        }

        AuthorizationResponse response = transport.authorize(cardToken, valorMonetario);
        if (response == null || response.responseCode() == null || response.responseCode().isBlank()) {
            throw new IllegalStateException("A rede de cartoes retornou uma resposta invalida");
        }
        return response;
    }

    public boolean sendAuthorizationRequest(String cardToken, BigDecimal amount) {
        return authorize(cardToken, amount).approved();
    }

    @FunctionalInterface
    public interface AuthorizationTransport {
        AuthorizationResponse authorize(String cardToken, BigDecimal amount);
    }

    public record AuthorizationResponse(boolean approved, String authorizationCode, String responseCode) {
    }
}

package br.com.ebc.credit.auth;

import br.com.ebc.credit.network.MastercardGateway;

import java.math.BigDecimal;
import java.util.Objects;

public class CardAuthorizationService {

    private final AuthorizationEngine authorizationEngine;
    private final MastercardGateway mastercardGateway;

    public CardAuthorizationService(
            AuthorizationEngine authorizationEngine,
            MastercardGateway mastercardGateway) {
        this.authorizationEngine = Objects.requireNonNull(
                authorizationEngine, "O motor de autorização deve ser informado.");
        this.mastercardGateway = Objects.requireNonNull(
                mastercardGateway, "O gateway de cartões deve ser informado.");
    }

    public AuthorizationResult authorize(AuthorizationRequest request) {
        Objects.requireNonNull(request, "A solicitação de autorização deve ser informada.");
        AuthorizationDecision riskDecision = authorizationEngine.avaliarTransacao(
                request.cardToken(), request.amount(), request.merchantCategory());
        if (!riskDecision.autorizada()) {
            return new AuthorizationResult(
                    false, null, riskDecision.motivo(), riskDecision.scoreRisco());
        }

        MastercardGateway.AuthorizationResponse networkResponse = mastercardGateway.authorize(
                request.cardToken(), request.amount());
        if (!networkResponse.approved()) {
            return new AuthorizationResult(
                    false, null, networkResponse.responseCode(), riskDecision.scoreRisco());
        }
        if (networkResponse.authorizationCode() == null
                || networkResponse.authorizationCode().isBlank()) {
            throw new IllegalStateException(
                    "A rede de cartões aprovou a transação sem código de autorização.");
        }
        return new AuthorizationResult(
                true,
                networkResponse.authorizationCode(),
                "AUTORIZACAO_APROVADA",
                riskDecision.scoreRisco());
    }

    public record AuthorizationRequest(
            String cardToken,
            BigDecimal amount,
            String merchantCategory) {
    }

    public record AuthorizationResult(
            boolean authorized,
            String authorizationCode,
            String reason,
            BigDecimal riskScore) {
    }
}

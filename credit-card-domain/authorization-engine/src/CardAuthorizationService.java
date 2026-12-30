// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.credit.auth;

import br.com.ebc.credit.network.MastercardGateway;

import java.math.BigDecimal;
import java.util.Objects;

public class CardAuthorizationService {

    private final AuthorizationEngine authorizationEngine;
    private final MastercardGateway mastercardGateway;
    private final CardRiskAuthorizationOrchestrator riskOrchestrator;

    public CardAuthorizationService(
            AuthorizationEngine authorizationEngine,
            MastercardGateway mastercardGateway) {
        this.authorizationEngine = Objects.requireNonNull(
                authorizationEngine, "O motor de autorização deve ser informado.");
        this.mastercardGateway = Objects.requireNonNull(
                mastercardGateway, "O gateway de cartões deve ser informado.");
        this.riskOrchestrator = new CardRiskAuthorizationOrchestrator(
                authorizationEngine,
                mastercardGateway);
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

    public CardRiskAuthorizationOrchestrator.AuthorizationResult authorize(
            CardRiskAuthorizationOrchestrator.RiskAuthorizationRequest request,
            CardRiskAuthorizationOrchestrator.RiskAssessmentContract riskAssessment) {
        return riskOrchestrator.authorize(request, riskAssessment);
    }

    public CardRiskAuthorizationOrchestrator.AuthorizationResult authorizeAndPublishAnalytics(
            CardRiskAuthorizationOrchestrator.RiskAuthorizationRequest request,
            CardRiskAuthorizationOrchestrator.RiskAssessmentContract riskAssessment,
            CardAuthorizationAnalyticsPublisher analyticsPublisher) {
        Objects.requireNonNull(
                analyticsPublisher,
                "O publicador de analytics deve ser informado.");
        CardRiskAuthorizationOrchestrator.AuthorizationResult result =
                riskOrchestrator.authorize(request, riskAssessment);
        analyticsPublisher.publish(request, result);
        return result;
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

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.credit;

import br.com.ebc.credit.auth.AuthorizationEngine;
import br.com.ebc.credit.auth.CardAuthorizationService;
import br.com.ebc.credit.auth.CardRiskAuthorizationOrchestrator;
import br.com.ebc.credit.auth.CardRiskAuthorizationOrchestrator.AuthorizationOutcome;
import br.com.ebc.credit.auth.CardRiskAuthorizationOrchestrator.AuthorizationStage;
import br.com.ebc.credit.auth.CardRiskAuthorizationOrchestrator.RiskAssessmentContract;
import br.com.ebc.credit.auth.CardRiskAuthorizationOrchestrator.RiskAuthorizationRequest;
import br.com.ebc.credit.network.MastercardGateway;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CardRiskAuthorizationOrchestratorTest {

    @Test
    void consomeContratoDoOrquestradorDeRiscoAntesDeAutorizarNaRede() {
        AtomicInteger networkCalls = new AtomicInteger();
        CardRiskAuthorizationOrchestrator service = service(
                networkCalls,
                true,
                "AUTH-CARD-1001",
                "00");
        RiskAssessmentContract assessment = RiskAssessmentContract.fromMap(
                assessmentPayload("CARD-1001", "APPROVE", 0, "CLEAR", false));

        CardRiskAuthorizationOrchestrator.AuthorizationResult result =
                service.authorize(request("CARD-1001"), assessment);

        assertTrue(result.authorized());
        assertFalse(result.requiresManualReview());
        assertEquals(AuthorizationOutcome.AUTHORIZED, result.outcome());
        assertEquals("AUTH-CARD-1001", result.authorizationCode());
        assertEquals(new BigDecimal("0.10"), result.riskScore());
        assertEquals("CLEAR", result.riskReason());
        assertEquals(1, networkCalls.get());
        assertEquals(
                List.of(
                        AuthorizationStage.CONTRACT_VALIDATED,
                        AuthorizationStage.RISK_APPROVED,
                        AuthorizationStage.LOCAL_APPROVED,
                        AuthorizationStage.NETWORK_PENDING,
                        AuthorizationStage.AUTHORIZED),
                result.transitions().stream()
                        .map(transition -> transition.to())
                        .toList());
        assertEquals("CARD-1001", result.asMap().get("transactionId"));
    }

    @Test
    void disponibilizaFluxoIntegradoPeloServicoDeAutorizacaoExistente() {
        AtomicInteger networkCalls = new AtomicInteger();
        MastercardGateway gateway = new MastercardGateway((token, amount) -> {
            networkCalls.incrementAndGet();
            return new MastercardGateway.AuthorizationResponse(
                    true,
                    "AUTH-CARD-ENTRY",
                    "00");
        });
        CardAuthorizationService service = new CardAuthorizationService(
                new AuthorizationEngine(),
                gateway);
        RiskAssessmentContract assessment = RiskAssessmentContract.fromMap(
                assessmentPayload("CARD-ENTRY", "APPROVE", 0, "CLEAR", false));

        CardRiskAuthorizationOrchestrator.AuthorizationResult result =
                service.authorize(request("CARD-ENTRY"), assessment);

        assertTrue(result.authorized());
        assertEquals(1, networkCalls.get());
    }

    @Test
    void mantémRevisãoManualERecusaForaDaRedeDeCartões() {
        AtomicInteger networkCalls = new AtomicInteger();
        CardRiskAuthorizationOrchestrator service = service(
                networkCalls,
                true,
                "AUTH-CARD-1002",
                "00");
        RiskAssessmentContract review = RiskAssessmentContract.fromMap(
                assessmentPayload(
                        "CARD-1002",
                        "REVIEW",
                        350,
                        "FRAUD_REVIEW",
                        true,
                        List.of("AMOUNT_ABOVE_PROFILE"),
                        List.of()));
        RiskAssessmentContract decline = RiskAssessmentContract.fromMap(
                assessmentPayload(
                        "CARD-1003",
                        "DECLINE",
                        1000,
                        "RESTRICTED_PARTY",
                        false,
                        List.of("AML_RESTRICTED_PARTY_MATCH"),
                        List.of("RESTRICTED_PARTY_MATCH")));

        CardRiskAuthorizationOrchestrator.AuthorizationResult reviewResult =
                service.authorize(request("CARD-1002"), review);
        CardRiskAuthorizationOrchestrator.AuthorizationResult declineResult =
                service.authorize(request("CARD-1003"), decline);

        assertTrue(reviewResult.requiresManualReview());
        assertEquals(AuthorizationOutcome.MANUAL_REVIEW, reviewResult.outcome());
        assertEquals(
                AuthorizationStage.RISK_REVIEW,
                reviewResult.finalStage());
        assertEquals(AuthorizationOutcome.DECLINED, declineResult.outcome());
        assertEquals(
                AuthorizationStage.RISK_DECLINED,
                declineResult.finalStage());
        assertEquals(0, networkCalls.get());
    }

    @Test
    void validaVinculoDaTransacaoESemanticaDoContrato() {
        AtomicInteger networkCalls = new AtomicInteger();
        CardRiskAuthorizationOrchestrator service = service(
                networkCalls,
                true,
                "AUTH-CARD-1004",
                "00");
        RiskAssessmentContract mismatched = RiskAssessmentContract.fromMap(
                assessmentPayload("CARD-OTHER", "APPROVE", 0, "CLEAR", false));
        RiskAssessmentContract inconsistent = RiskAssessmentContract.fromMap(
                assessmentPayload("CARD-1004", "APPROVE", 300, "CLEAR", false));
        RiskAssessmentContract contradictoryCompliance = RiskAssessmentContract.fromMap(
                assessmentPayload(
                        "CARD-1004",
                        "APPROVE",
                        0,
                        "CLEAR",
                        false,
                        List.of("AML_RESTRICTED_PARTY_MATCH"),
                        List.of()));
        RiskAssessmentContract missingComplianceFactor = RiskAssessmentContract.fromMap(
                assessmentPayload(
                        "CARD-1004",
                        "REVIEW",
                        350,
                        "AML_ALERT",
                        true,
                        List.of(),
                        List.of("SUSPICIOUS_STRUCTURING")));

        assertThrows(
                IllegalArgumentException.class,
                () -> service.authorize(request("CARD-1004"), mismatched));
        assertThrows(
                IllegalArgumentException.class,
                () -> service.authorize(request("CARD-1004"), inconsistent));
        assertThrows(
                IllegalArgumentException.class,
                () -> service.authorize(
                        request("CARD-1004"),
                        contradictoryCompliance));
        assertThrows(
                IllegalArgumentException.class,
                () -> service.authorize(
                        request("CARD-1004"),
                        missingComplianceFactor));
        assertThrows(
                IllegalArgumentException.class,
                () -> RiskAssessmentContract.fromMap(
                        assessmentPayload(
                                "CARD-1004",
                                "APPROVE",
                                1.5,
                                "CLEAR",
                                false)));
        assertEquals(0, networkCalls.get());
    }

    @Test
    void recusaLocalmenteMesmoQuandoOContratoRemotoAprova() {
        AtomicInteger networkCalls = new AtomicInteger();
        CardRiskAuthorizationOrchestrator service = service(
                networkCalls,
                true,
                "AUTH-CARD-1005",
                "00");
        RiskAssessmentContract assessment = RiskAssessmentContract.fromMap(
                assessmentPayload("CARD-1005", "APPROVE", 100, "CLEAR", false));

        CardRiskAuthorizationOrchestrator.AuthorizationResult result =
                service.authorize(
                        new RiskAuthorizationRequest(
                                "CARD-1005",
                                "token-1005",
                                new BigDecimal("10000.01"),
                                "5411"),
                        assessment);

        assertFalse(result.authorized());
        assertEquals(AuthorizationOutcome.DECLINED, result.outcome());
        assertEquals("VALOR_EXIGE_ANALISE_ADICIONAL", result.reason());
        assertEquals(
                AuthorizationStage.LOCAL_DECLINED,
                result.finalStage());
        assertEquals(new BigDecimal("0.75"), result.riskScore());
        assertEquals(0, networkCalls.get());
    }

    @Test
    void registraRecusaDaRedeDepoisDaDuplaAprovacao() {
        AtomicInteger networkCalls = new AtomicInteger();
        CardRiskAuthorizationOrchestrator service = service(
                networkCalls,
                false,
                null,
                "05");
        RiskAssessmentContract assessment = RiskAssessmentContract.fromMap(
                assessmentPayload("CARD-1006", "APPROVE", 0, "CLEAR", false));

        CardRiskAuthorizationOrchestrator.AuthorizationResult result =
                service.authorize(request("CARD-1006"), assessment);

        assertEquals(AuthorizationOutcome.DECLINED, result.outcome());
        assertEquals("05", result.reason());
        assertEquals(
                AuthorizationStage.NETWORK_DECLINED,
                result.finalStage());
        assertEquals(1, networkCalls.get());
    }

    @Test
    void processaVolumeConcorrenteSemMisturarTransacoes() {
        int requests = 20_000;
        AtomicInteger networkCalls = new AtomicInteger();
        CardRiskAuthorizationOrchestrator service = service(
                networkCalls,
                true,
                "AUTH-STRESS",
                "00");

        IntStream.range(0, requests).parallel().forEach(index -> {
            String transactionId = "CARD-STRESS-" + index;
            RiskAssessmentContract assessment =
                    RiskAssessmentContract.fromMap(
                            assessmentPayload(
                                    transactionId,
                                    "APPROVE",
                                    0,
                                    "CLEAR",
                                    false));
            CardRiskAuthorizationOrchestrator.AuthorizationResult result =
                    service.authorize(request(transactionId), assessment);
            if (!transactionId.equals(result.transactionId())
                    || !result.authorized()) {
                throw new AssertionError(
                        "Falha na autorização concorrente " + transactionId);
            }
        });

        assertEquals(requests, networkCalls.get());
    }

    private CardRiskAuthorizationOrchestrator service(
            AtomicInteger networkCalls,
            boolean networkApproved,
            String authorizationCode,
            String responseCode) {
        MastercardGateway gateway = new MastercardGateway((token, amount) -> {
            networkCalls.incrementAndGet();
            return new MastercardGateway.AuthorizationResponse(
                    networkApproved,
                    authorizationCode,
                    responseCode);
        });
        return new CardRiskAuthorizationOrchestrator(
                new AuthorizationEngine(),
                gateway);
    }

    private RiskAuthorizationRequest request(String transactionId) {
        return new RiskAuthorizationRequest(
                transactionId,
                "token-" + transactionId,
                new BigDecimal("450.00"),
                "5411");
    }

    private Map<String, Object> assessmentPayload(
            String transactionId,
            String decision,
            Number score,
            String reason,
            boolean manualReview) {
        return assessmentPayload(
                transactionId,
                decision,
                score,
                reason,
                manualReview,
                List.of(),
                List.of());
    }

    private Map<String, Object> assessmentPayload(
            String transactionId,
            String decision,
            Number score,
            String reason,
            boolean manualReview,
            List<String> factors,
            List<String> alertTypes) {
        return Map.of(
                "transactionId", transactionId,
                "decision", decision,
                "score", score,
                "reason", reason,
                "factors", factors,
                "alertTypes", alertTypes,
                "requiresManualReview", manualReview);
    }
}

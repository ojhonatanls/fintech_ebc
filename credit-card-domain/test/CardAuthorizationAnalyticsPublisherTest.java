// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.credit.auth;

import br.com.ebc.credit.auth.CardRiskAuthorizationOrchestrator.AuthorizationResult;
import br.com.ebc.credit.auth.CardRiskAuthorizationOrchestrator.RiskAssessmentContract;
import br.com.ebc.credit.auth.CardRiskAuthorizationOrchestrator.RiskAuthorizationRequest;
import br.com.ebc.credit.auth.CardRiskAuthorizationOrchestrator.RiskDecision;
import br.com.ebc.credit.network.MastercardGateway;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CardAuthorizationAnalyticsPublisherTest {

    private static final Clock EVENT_CLOCK = Clock.fixed(
            Instant.parse("2026-12-07T10:15:30Z"),
            ZoneOffset.UTC);

    @Test
    void publicaContratoSemTokenOuCodigoDaRede() {
        List<Map<String, Object>> events = new ArrayList<>();
        CardAuthorizationAnalyticsPublisher publisher = publisher(
                events::add,
                () -> "evt-card-0001");
        CardAuthorizationService service = service((token, amount) ->
                new MastercardGateway.AuthorizationResponse(
                        true,
                        "AUTH-SENSITIVE-001",
                        "00"));
        RiskAuthorizationRequest request = request(
                "card-tx-0001",
                "token-sensitive-001");

        AuthorizationResult result = service.authorizeAndPublishAnalytics(
                request,
                assessment(
                        "card-tx-0001",
                        RiskDecision.APPROVE,
                        100,
                        "CLEAR",
                        List.of("LOW_AMOUNT", "KNOWN_MERCHANT"),
                        List.of(),
                        false),
                publisher);

        assertTrue(result.authorized());
        assertEquals(1, events.size());
        Map<String, Object> event = events.get(0);
        assertEquals("CARD_AUTHORIZATION_DECIDED", event.get("eventType"));
        assertEquals("card-tx-0001", event.get("transactionId"));
        assertEquals("2026-12-07T10:15:30Z", event.get("occurredAt"));
        assertEquals("125.50", event.get("amount"));
        assertEquals("AUTHORIZED", event.get("decision"));
        assertEquals("0.1", event.get("riskScore"));
        assertEquals(
                List.of(
                        "RECEIVED",
                        "CONTRACT_VALIDATED",
                        "RISK_APPROVED",
                        "LOCAL_APPROVED",
                        "NETWORK_PENDING",
                        "AUTHORIZED"),
                event.get("stagePath"));
        assertEquals(
                "4364fcd0de1d2445d0cf0e9b7b20c2aca1d90d7fb4c6d81fc5a51cb4f7adcc10",
                event.get("sourceDigest"));
        assertFalse(event.containsKey("cardToken"));
        assertFalse(event.containsKey("authorizationCode"));
        assertFalse(event.containsKey("riskAssessmentDigest"));
        assertFalse(event.toString().contains("token-sensitive-001"));
        assertFalse(event.toString().contains("AUTH-SENSITIVE-001"));
    }

    @Test
    void vinculaDigestDaAvaliacaoAoEventoDeAutorizacao() {
        List<Map<String, Object>> events = new ArrayList<>();
        String digest = "a".repeat(64);
        RiskAssessmentContract assessment = RiskAssessmentContract.fromMap(Map.of(
                "transactionId", "card-tx-digest",
                "decision", "APPROVE",
                "score", 100,
                "reason", "CLEAR",
                "factors", List.of("LOW_AMOUNT"),
                "alertTypes", List.of(),
                "requiresManualReview", false,
                "assessmentDigest", digest));
        CardAuthorizationService service = service((token, amount) ->
                new MastercardGateway.AuthorizationResponse(true, "AUTH-DIGEST", "00"));

        service.authorizeAndPublishAnalytics(
                request("card-tx-digest", "token-digest"),
                assessment,
                publisher(events::add, () -> "evt-card-digest"));

        assertEquals(digest, events.get(0).get("riskAssessmentDigest"));
        assertEquals(64, events.get(0).get("sourceDigest").toString().length());
        assertThrows(IllegalArgumentException.class, () ->
                RiskAssessmentContract.fromMap(Map.of(
                        "transactionId", "card-tx-digest",
                        "decision", "APPROVE",
                        "score", 100,
                        "reason", "CLEAR",
                        "factors", List.of(),
                        "alertTypes", List.of(),
                        "requiresManualReview", false,
                        "assessmentDigest", "short")));
    }

    @Test
    void sourceDigestIncluiProvenienciaSemAlterarEventoLegado() {
        List<Map<String, Object>> events = new ArrayList<>();
        CardAuthorizationService service = service((token, amount) ->
                new MastercardGateway.AuthorizationResponse(true, "AUTH-DIGEST", "00"));
        CardAuthorizationAnalyticsPublisher publisher = publisher(
                events::add,
                () -> "evt-card-digest-replay");
        RiskAuthorizationRequest request = request(
                "card-tx-digest-replay",
                "token-digest-replay");

        service.authorizeAndPublishAnalytics(
                request,
                RiskAssessmentContract.fromMap(Map.of(
                        "transactionId", "card-tx-digest-replay",
                        "decision", "APPROVE",
                        "score", 100,
                        "reason", "CLEAR",
                        "factors", List.of("LOW_AMOUNT"),
                        "alertTypes", List.of(),
                        "requiresManualReview", false,
                        "assessmentDigest", "a".repeat(64))),
                publisher);
        String firstSourceDigest = (String) events.get(0).get("sourceDigest");
        service.authorizeAndPublishAnalytics(
                request,
                RiskAssessmentContract.fromMap(Map.of(
                        "transactionId", "card-tx-digest-replay",
                        "decision", "APPROVE",
                        "score", 100,
                        "reason", "CLEAR",
                        "factors", List.of("LOW_AMOUNT"),
                        "alertTypes", List.of(),
                        "requiresManualReview", false,
                        "assessmentDigest", "b".repeat(64))),
                publisher);

        assertEquals(2, events.size());
        assertEquals(
                "a".repeat(64),
                events.get(0).get("riskAssessmentDigest"));
        assertEquals(
                "b".repeat(64),
                events.get(1).get("riskAssessmentDigest"));
        assertFalse(firstSourceDigest.equals(events.get(1).get("sourceDigest")));
    }

    @Test
    void rejeitaValorDaAvaliacaoDivergenteEAceitaNuloLegado() {
        AtomicInteger networkCalls = new AtomicInteger();
        CardAuthorizationService service = service((token, amount) -> {
            networkCalls.incrementAndGet();
            return new MastercardGateway.AuthorizationResponse(true, "AUTH-AMOUNT", "00");
        });
        Map<String, Object> payload = new java.util.HashMap<>(Map.of(
                "transactionId", "card-tx-amount",
                "decision", "APPROVE",
                "score", 100,
                "reason", "CLEAR",
                "factors", List.of("LOW_AMOUNT"),
                "alertTypes", List.of(),
                "requiresManualReview", false,
                "assessmentAmount", "125.51"));
        RiskAssessmentContract mismatched =
                RiskAssessmentContract.fromMap(payload);

        assertThrows(IllegalArgumentException.class, () ->
                service.authorizeAndPublishAnalytics(
                        request("card-tx-amount", "token-amount"),
                        mismatched,
                        publisher(event -> { }, () -> "evt-card-amount")));
        assertEquals(0, networkCalls.get());

        payload.put("assessmentAmount", null);
        RiskAssessmentContract legacy =
                RiskAssessmentContract.fromMap(payload);
        assertFalse(legacy.asMap().containsKey("assessmentAmount"));
    }

    @Test
    void publicaRevisaoManualSemConsultarRede() {
        AtomicInteger networkCalls = new AtomicInteger();
        List<Map<String, Object>> events = new ArrayList<>();
        CardAuthorizationService service = service((token, amount) -> {
            networkCalls.incrementAndGet();
            return new MastercardGateway.AuthorizationResponse(
                    true,
                    "AUTH-NEVER-USED",
                    "00");
        });

        AuthorizationResult result = service.authorizeAndPublishAnalytics(
                request("card-tx-review", "token-review"),
                assessment(
                        "card-tx-review",
                        RiskDecision.REVIEW,
                        350,
                        "FRAUD_REVIEW",
                        List.of("AML_VELOCITY", "DEVICE_CHANGE"),
                        List.of("VELOCITY"),
                        true),
                publisher(events::add, () -> "evt-card-review"));

        assertTrue(result.requiresManualReview());
        assertEquals(0, networkCalls.get());
        assertEquals("MANUAL_REVIEW", events.get(0).get("decision"));
        assertEquals("RISK_REVIEW", events.get(0).get("finalStage"));
        assertEquals(Boolean.TRUE, events.get(0).get("requiresManualReview"));
    }

    @Test
    void propagaFalhaDoTransporteDepoisDaDecisao() {
        CardAuthorizationService service = service((token, amount) ->
                new MastercardGateway.AuthorizationResponse(true, "AUTH-1", "00"));
        CardAuthorizationAnalyticsPublisher publisher = publisher(
                event -> {
                    throw new IllegalStateException("pipeline indisponível");
                },
                () -> "evt-card-failed");

        assertThrows(IllegalStateException.class, () ->
                service.authorizeAndPublishAnalytics(
                        request("card-tx-failed", "token-failed"),
                        assessment(
                                "card-tx-failed",
                                RiskDecision.APPROVE,
                                100,
                                "CLEAR",
                                List.of(),
                                List.of(),
                                false),
                        publisher));
    }

    @Test
    void publicaDezMilEventosSemColisaoDeIdentidade() {
        ConcurrentHashMap<String, Map<String, Object>> published =
                new ConcurrentHashMap<>();
        AtomicInteger eventSequence = new AtomicInteger();
        CardAuthorizationAnalyticsPublisher publisher = publisher(
                event -> published.put(
                        (String) event.get("eventId"),
                        event),
                () -> "evt-volume-" + eventSequence.incrementAndGet());
        CardAuthorizationService service = service((token, amount) ->
                new MastercardGateway.AuthorizationResponse(
                        true,
                        "AUTH-VOLUME",
                        "00"));
        int eventCount = 10_000;

        java.util.stream.IntStream.range(0, eventCount)
                .parallel()
                .forEach(index -> {
                    String transactionId = "card-volume-" + index;
                    service.authorizeAndPublishAnalytics(
                            request(transactionId, "token-volume-" + index),
                            assessment(
                                    transactionId,
                                    RiskDecision.APPROVE,
                                    100,
                                    "CLEAR",
                                    List.of("LOW_AMOUNT"),
                                    List.of(),
                                    false),
                            publisher);
                });

        assertEquals(eventCount, published.size());
        assertEquals(
                eventCount,
                published.values().stream()
                        .map(event -> event.get("transactionId"))
                        .distinct()
                        .count());
        assertTrue(published.values().stream().allMatch(event ->
                ((String) event.get("sourceDigest")).length() == 64));
    }

    private CardAuthorizationAnalyticsPublisher publisher(
            CardAuthorizationAnalyticsPublisher.EventTransport transport,
            java.util.function.Supplier<String> eventIdSupplier) {
        return new CardAuthorizationAnalyticsPublisher(
                transport,
                EVENT_CLOCK,
                eventIdSupplier);
    }

    private CardAuthorizationService service(
            MastercardGateway.AuthorizationTransport transport) {
        return new CardAuthorizationService(
                new AuthorizationEngine(),
                new MastercardGateway(transport));
    }

    private RiskAuthorizationRequest request(
            String transactionId,
            String cardToken) {
        return new RiskAuthorizationRequest(
                transactionId,
                cardToken,
                new BigDecimal("125.50"),
                "5411");
    }

    private RiskAssessmentContract assessment(
            String transactionId,
            RiskDecision decision,
            int score,
            String reason,
            List<String> factors,
            List<String> alertTypes,
            boolean manualReview) {
        return new RiskAssessmentContract(
                transactionId,
                decision,
                score,
                reason,
                factors,
                alertTypes,
                manualReview);
    }
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.boletos;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BoletoRiskGateTest {

    private static final long ASSESSED_AT = 1_796_652_930_000L;
    private static final String PYTHON_DIGEST =
            "70a76131d195cb879d0378a5f94ae6d52674046adaf391628f39a242fe5d6d59";

    @Test
    void aceitaContratoPythonELiberaAEmissao() {
        BoletoRiskGate gate = gate(request ->
                approvedAssessment(
                        request.transactionId(),
                        request.amount().toPlainString(),
                        request.dueDate().toString()));

        BoletoRiskGate.GateResult result = gate.evaluate(request(
                "boleto-tx-001",
                "50.00"));

        assertEquals(BoletoRiskGate.Outcome.APPROVED, result.outcome());
        assertEquals(PYTHON_DIGEST, result.assessment().assessmentDigest());
        assertEquals(
                BoletoRiskGate.IssuanceStage.APPROVED_FOR_ISSUANCE,
                result.transitions().get(result.transitions().size() - 1).to());
    }

    @Test
    void revisaoERecusaNaoAutorizamEmissao() {
        BoletoRiskGate reviewGate = gate(request -> assessment(
                request.transactionId(),
                request.amount().toPlainString(),
                request.dueDate().toString(),
                "REVIEW",
                350,
                "FRAUD_REVIEW",
                List.of("NEW_ACCOUNT"),
                List.of(),
                true));
        BoletoRiskGate declineGate = gate(request -> assessment(
                request.transactionId(),
                request.amount().toPlainString(),
                request.dueDate().toString(),
                "DECLINE",
                700,
                "FRAUD_DECLINE",
                List.of("DISTANT_LOCATION"),
                List.of(),
                false));

        assertEquals(
                BoletoRiskGate.Outcome.MANUAL_REVIEW,
                reviewGate.evaluate(request("boleto-review", "50.00")).outcome());
        assertEquals(
                BoletoRiskGate.Outcome.DECLINED,
                declineGate.evaluate(request("boleto-decline", "50.00")).outcome());
    }

    @Test
    void rejeitaContratoVinculadoAOutroValorOuVencimento() {
        BoletoRiskGate gate = gate(request -> approvedAssessment(
                request.transactionId(),
                "51.00",
                request.dueDate().toString()));

        assertThrows(
                IllegalArgumentException.class,
                () -> gate.evaluate(request("boleto-mismatch", "50.00")));
    }

    @Test
    void avaliaMilContratosSemMisturarTransacoes() {
        AtomicInteger responses = new AtomicInteger();
        BoletoRiskGate gate = gate(request -> {
            responses.incrementAndGet();
            return approvedAssessment(
                    request.transactionId(),
                    request.amount().toPlainString(),
                    request.dueDate().toString());
        });
        int transactionCount = 1000;
        List<BoletoRiskGate.GateResult> results =
                java.util.Collections.synchronizedList(new ArrayList<>());

        IntStream.range(0, transactionCount)
                .parallel()
                .forEach(index -> results.add(gate.evaluate(request(
                        "boleto-volume-" + index,
                        "50.00"))));

        assertEquals(transactionCount, results.size());
        assertEquals(transactionCount, responses.get());
        assertEquals(
                transactionCount,
                results.stream()
                        .map(BoletoRiskGate.GateResult::transactionId)
                        .distinct()
                        .count());
    }

    @Test
    void rejeitaRequisicoesMonetariasInvalidasAntesDeConsultarRisco() {
        AtomicInteger calls = new AtomicInteger();
        BoletoRiskGate gate = gate(request -> {
            calls.incrementAndGet();
            return approvedAssessment(
                    request.transactionId(),
                    request.amount().toPlainString(),
                    request.dueDate().toString());
        });

        assertThrows(
                IllegalArgumentException.class,
                () -> gate.evaluate(request("boleto-zero", "0.00")));
        assertThrows(
                IllegalArgumentException.class,
                () -> gate.evaluate(request("boleto-fraction", "10.001")));
        assertEquals(0, calls.get());
    }

    private BoletoRiskGate gate(BoletoRiskGate.RiskAssessmentProvider provider) {
        return new BoletoRiskGate(provider);
    }

    private BoletoRiskGate.IssuanceRequest request(
            String transactionId,
            String amount) {
        return new BoletoRiskGate.IssuanceRequest(
                transactionId,
                "merchant-001",
                new BigDecimal(amount),
                LocalDate.of(2026, 12, 22));
    }

    private Map<String, Object> approvedAssessment(
            String transactionId,
            String amount,
            String dueDate) {
        if ("boleto-tx-001".equals(transactionId)
                && "50.00".equals(amount)
                && "2026-12-22".equals(dueDate)) {
            return Map.ofEntries(
                    Map.entry("schemaVersion", "1.0"),
                    Map.entry("paymentRail", "BOLETO"),
                    Map.entry("transactionId", transactionId),
                    Map.entry("amount", amount),
                    Map.entry("dueDate", dueDate),
                    Map.entry("decision", "APPROVE"),
                    Map.entry("score", 0),
                    Map.entry("reason", "CLEAR"),
                    Map.entry("factors", List.of()),
                    Map.entry("alertTypes", List.of()),
                    Map.entry("requiresManualReview", false),
                    Map.entry("assessedAtEpochMillis", ASSESSED_AT),
                    Map.entry("assessmentDigest", PYTHON_DIGEST));
        }
        return assessment(
                transactionId,
                amount,
                dueDate,
                "APPROVE",
                0,
                "CLEAR",
                List.of(),
                List.of(),
                false);
    }

    private Map<String, Object> assessment(
            String transactionId,
            String amount,
            String dueDate,
            String decision,
            int score,
            String reason,
            List<String> factors,
            List<String> alertTypes,
            boolean manualReview) {
        return Map.ofEntries(
                Map.entry("schemaVersion", "1.0"),
                Map.entry("paymentRail", "BOLETO"),
                Map.entry("transactionId", transactionId),
                Map.entry("amount", amount),
                Map.entry("dueDate", dueDate),
                Map.entry("decision", decision),
                Map.entry("score", score),
                Map.entry("reason", reason),
                Map.entry("factors", factors),
                Map.entry("alertTypes", alertTypes),
                Map.entry("requiresManualReview", manualReview),
                Map.entry("assessedAtEpochMillis", ASSESSED_AT),
                Map.entry("assessmentDigest",
                        digest(
                        transactionId,
                        amount,
                        dueDate,
                        decision,
                        score,
                        reason,
                        factors,
                        alertTypes,
                        manualReview)));
    }

    private String digest(
            String transactionId,
            String amount,
            String dueDate,
            String decision,
            int score,
            String reason,
            List<String> factors,
            List<String> alertTypes,
            boolean manualReview) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String value : List.of(
                    "1.0",
                    "BOLETO",
                    transactionId,
                    amount,
                    dueDate,
                    decision,
                    Integer.toString(score),
                    reason,
                    manualReview ? "true" : "false",
                    Long.toString(ASSESSED_AT))) {
                updateText(digest, value);
            }
            updateList(digest, factors);
            updateList(digest, alertTypes);
            return HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private void updateList(MessageDigest digest, List<String> values) {
        digest.update(ByteBuffer.allocate(Integer.BYTES)
                .putInt(values.size())
                .array());
        values.forEach(value -> updateText(digest, value));
    }

    private void updateText(MessageDigest digest, String value) {
        byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES)
                .putInt(encoded.length)
                .array());
        digest.update(encoded);
    }
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.credit.auth;

import br.com.ebc.credit.auth.CardAuthorizationHoldLedger.AuthorizationHold;
import br.com.ebc.credit.auth.CardAuthorizationHoldLedger.CaptureReceipt;
import br.com.ebc.credit.auth.CardAuthorizationHoldLedger.HoldConflictException;
import br.com.ebc.credit.auth.CardAuthorizationHoldLedger.HoldStatus;
import br.com.ebc.credit.auth.CardRiskAuthorizationOrchestrator.AuthorizationOutcome;
import br.com.ebc.credit.auth.CardRiskAuthorizationOrchestrator.AuthorizationResult;
import br.com.ebc.credit.auth.CardRiskAuthorizationOrchestrator.AuthorizationStage;
import br.com.ebc.credit.auth.CardRiskAuthorizationOrchestrator.AuthorizationTransition;
import br.com.ebc.credit.auth.CardRiskAuthorizationOrchestrator.RiskAuthorizationRequest;
import br.com.ebc.credit.auth.CardRiskAuthorizationOrchestrator.RiskDecision;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CardAuthorizationHoldLedgerTest {

    private static final Instant NOW = Instant.parse("2026-12-07T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void reservesOnlyApprovedAuthorizationAndTracksInitialExposure() {
        CardAuthorizationHoldLedger ledger = ledger();

        AuthorizationHold hold = ledger.reserve(
                "card-001",
                request("tx-001", "250.00"),
                result("tx-001", AuthorizationOutcome.AUTHORIZED, "AUTH-001"),
                NOW.plusSeconds(600));

        assertEquals("tx-001", hold.transactionId());
        assertEquals("card-001", hold.cardId());
        assertEquals(money("250.00"), hold.authorizedAmount());
        assertEquals(money("0.00"), hold.capturedAmount());
        assertEquals(money("250.00"), hold.remainingAmount());
        assertEquals(HoldStatus.OPEN, hold.status());
        assertEquals(1, hold.version());
        assertEquals(money("250.00"), ledger.outstandingExposure("card-001"));
        assertEquals(money("750.00"),
                ledger.availableCredit("card-001", money("1000.00")));
        assertTrue(ledger.verifyAudit());
    }

    @Test
    void sameAuthorizationIsIdempotentAndDoesNotStoreCardToken() {
        CardAuthorizationHoldLedger ledger = ledger();
        RiskAuthorizationRequest request = request("tx-001", "250.00");
        AuthorizationResult result = result(
                "tx-001", AuthorizationOutcome.AUTHORIZED, "AUTH-001");

        AuthorizationHold first = ledger.reserve(
                "card-001", request, result, NOW.plusSeconds(600));
        AuthorizationHold duplicate = ledger.reserve(
                "card-001", request, result, NOW.plusSeconds(600));

        assertEquals(first, duplicate);
        assertEquals(1, ledger.auditTrail().size());
        assertFalse(duplicate.asMap().containsKey("cardToken"));
        assertFalse(duplicate.asMap().toString().contains("secret-token"));
    }

    @Test
    void transactionAuthorizationCodeAndExpiryMustRemainConsistent() {
        CardAuthorizationHoldLedger ledger = ledger();
        ledger.reserve(
                "card-001",
                request("tx-001", "250.00"),
                result("tx-001", AuthorizationOutcome.AUTHORIZED, "AUTH-001"),
                NOW.plusSeconds(600));

        assertThrows(HoldConflictException.class, () -> ledger.reserve(
                "card-002",
                request("tx-001", "250.00"),
                result("tx-001", AuthorizationOutcome.AUTHORIZED, "AUTH-001"),
                NOW.plusSeconds(600)));
        assertThrows(HoldConflictException.class, () -> ledger.reserve(
                "card-001",
                request("tx-001", "251.00"),
                result("tx-001", AuthorizationOutcome.AUTHORIZED, "AUTH-001"),
                NOW.plusSeconds(600)));
        assertThrows(HoldConflictException.class, () -> ledger.reserve(
                "card-001",
                request("tx-001", "250.00"),
                result("tx-001", AuthorizationOutcome.AUTHORIZED, "AUTH-001"),
                NOW.plusSeconds(601)));
    }

    @Test
    void authorizationCodeCannotBeReusedAcrossTransactions() {
        CardAuthorizationHoldLedger ledger = ledger();
        ledger.reserve(
                "card-001",
                request("tx-001", "50.00"),
                result("tx-001", AuthorizationOutcome.AUTHORIZED, "AUTH-DUP"),
                NOW.plusSeconds(600));

        assertThrows(HoldConflictException.class, () -> ledger.reserve(
                "card-001",
                request("tx-002", "50.00"),
                result("tx-002", AuthorizationOutcome.AUTHORIZED, "AUTH-DUP"),
                NOW.plusSeconds(600)));
        assertNull(ledger.find("tx-002"));
    }

    @Test
    void requiresApprovedMatchingRequestAndFutureExpiry() {
        CardAuthorizationHoldLedger ledger = ledger();

        assertThrows(IllegalArgumentException.class, () -> ledger.reserve(
                "card-001",
                request("tx-001", "10.00"),
                result("other-tx", AuthorizationOutcome.AUTHORIZED, "AUTH-001"),
                NOW.plusSeconds(600)));
        assertThrows(IllegalArgumentException.class, () -> ledger.reserve(
                "card-001",
                request("tx-002", "10.00"),
                result("tx-002", AuthorizationOutcome.MANUAL_REVIEW, null),
                NOW.plusSeconds(600)));
        assertThrows(IllegalArgumentException.class, () -> ledger.reserve(
                "card-001",
                request("tx-003", "10.00"),
                result("tx-003", AuthorizationOutcome.DECLINED, null),
                NOW.plusSeconds(600)));
        assertThrows(IllegalArgumentException.class, () -> ledger.reserve(
                "card-001",
                request("tx-004", "10.00"),
                result("tx-004", AuthorizationOutcome.AUTHORIZED, "AUTH-004"),
                NOW));
        assertTrue(ledger.auditTrail().isEmpty());
    }

    @Test
    void requiresCompletedNetworkApprovalStageAndApprovedRiskDecision() {
        CardAuthorizationHoldLedger ledger = ledger();
        AuthorizationResult incomplete = new AuthorizationResult(
                "tx-incomplete",
                AuthorizationOutcome.AUTHORIZED,
                "APPROVED",
                "AUTH-INCOMPLETE",
                new BigDecimal("0.10"),
                RiskDecision.APPROVE,
                "CLEAR",
                List.of(),
                List.of(),
                List.of(new AuthorizationTransition(
                        AuthorizationStage.NETWORK_PENDING,
                        AuthorizationStage.NETWORK_PENDING,
                        "INCOMPLETE",
                        NOW)));
        AuthorizationResult manualRisk = new AuthorizationResult(
                "tx-review",
                AuthorizationOutcome.AUTHORIZED,
                "APPROVED",
                "AUTH-REVIEW",
                new BigDecimal("0.10"),
                RiskDecision.REVIEW,
                "FRAUD_REVIEW",
                List.of(),
                List.of(),
                List.of(new AuthorizationTransition(
                        AuthorizationStage.NETWORK_PENDING,
                        AuthorizationStage.AUTHORIZED,
                        "INCONSISTENT",
                        NOW)));

        assertThrows(IllegalArgumentException.class, () -> ledger.reserve(
                "card-001",
                request("tx-incomplete", "10.00"),
                incomplete,
                NOW.plusSeconds(600)));
        assertThrows(IllegalArgumentException.class, () -> ledger.reserve(
                "card-001",
                request("tx-review", "10.00"),
                manualRisk,
                NOW.plusSeconds(600)));
        assertTrue(ledger.auditTrail().isEmpty());
    }

    @Test
    void rejectsMalformedCardTransactionAmountAndCapacity() {
        CardAuthorizationHoldLedger ledger = ledger();
        assertThrows(IllegalArgumentException.class, () -> ledger.reserve(
                " ",
                request("tx-001", "10.00"),
                result("tx-001", AuthorizationOutcome.AUTHORIZED, "AUTH-001"),
                NOW.plusSeconds(600)));
        assertThrows(IllegalArgumentException.class, () -> ledger.reserve(
                "card-001",
                request("tx-001", "0.00"),
                result("tx-001", AuthorizationOutcome.AUTHORIZED, "AUTH-001"),
                NOW.plusSeconds(600)));
        assertThrows(IllegalArgumentException.class, () -> ledger.reserve(
                "card-001",
                request("tx-001", "10.001"),
                result("tx-001", AuthorizationOutcome.AUTHORIZED, "AUTH-001"),
                NOW.plusSeconds(600)));

        CardAuthorizationHoldLedger limited = new CardAuthorizationHoldLedger(CLOCK, 1);
        limited.reserve(
                "card-001",
                request("tx-001", "10.00"),
                result("tx-001", AuthorizationOutcome.AUTHORIZED, "AUTH-001"),
                NOW.plusSeconds(600));
        assertThrows(IllegalStateException.class, () -> limited.reserve(
                "card-001",
                request("tx-002", "10.00"),
                result("tx-002", AuthorizationOutcome.AUTHORIZED, "AUTH-002"),
                NOW.plusSeconds(600)));
    }

    @Test
    void supportsPartialCapturesUntilAuthorizationIsFullyCaptured() {
        CardAuthorizationHoldLedger ledger = ledger();
        reserve(ledger, "tx-001", "100.00", "AUTH-001");

        CaptureReceipt first = ledger.capture("tx-001", "capture-001", money("35.50"));
        CaptureReceipt second = ledger.capture("tx-001", "capture-002", money("64.50"));

        assertEquals(HoldStatus.PARTIALLY_CAPTURED, first.status());
        assertEquals(money("35.50"), first.cumulativeCaptured());
        assertEquals(money("64.50"), first.remainingAuthorized());
        assertEquals(HoldStatus.CAPTURED, second.status());
        assertEquals(money("100.00"), second.cumulativeCaptured());
        assertEquals(money("0.00"), second.remainingAuthorized());
        assertEquals(HoldStatus.CAPTURED, ledger.find("tx-001").status());
        assertEquals(money("100.00"), ledger.outstandingExposure("card-001"));
        assertEquals(money("0.00"),
                ledger.availableCredit("card-001", money("100.00")));
    }

    @Test
    void repeatedCaptureIsIdempotentButConflictingCaptureIdIsRejected() {
        CardAuthorizationHoldLedger ledger = ledger();
        reserve(ledger, "tx-001", "100.00", "AUTH-001");

        CaptureReceipt first = ledger.capture(
                "tx-001", "capture-same", money("20.00"));
        CaptureReceipt duplicate = ledger.capture(
                "tx-001", "capture-same", money("20.00"));

        assertEquals(first, duplicate);
        assertEquals(1, ledger.captures("tx-001").size());
        assertEquals(2, ledger.auditTrail().size());
        assertThrows(HoldConflictException.class, () -> ledger.capture(
                "tx-001", "capture-same", money("21.00")));
        assertThrows(HoldConflictException.class, () -> ledger.capture(
                "tx-002", "capture-same", money("20.00")));
    }

    @Test
    void captureCannotExceedRemainingAuthorizationOrUseInvalidValues() {
        CardAuthorizationHoldLedger ledger = ledger();
        reserve(ledger, "tx-001", "100.00", "AUTH-001");
        ledger.capture("tx-001", "capture-001", money("75.00"));

        assertThrows(HoldConflictException.class, () -> ledger.capture(
                "tx-001", "capture-002", money("25.01")));
        assertThrows(IllegalArgumentException.class, () -> ledger.capture(
                "tx-001", "capture-zero", money("0.00")));
        assertThrows(IllegalArgumentException.class, () -> ledger.capture(
                "tx-001", "capture-fraction", money("1.001")));
        assertEquals(money("75.00"), ledger.find("tx-001").capturedAmount());
        assertEquals(1, ledger.captures("tx-001").size());
    }

    @Test
    void captureRequiresExistingUnexpiredActiveAuthorization() {
        CardAuthorizationHoldLedger ledger = ledger();
        assertThrows(IllegalArgumentException.class, () -> ledger.capture(
                "tx-missing", "capture-001", money("10.00")));

        reserve(ledger, "tx-001", "100.00", "AUTH-001");
        ledger.expireDue(NOW.plusSeconds(600));

        assertThrows(HoldConflictException.class, () -> ledger.capture(
                "tx-001", "capture-002", money("10.00")));
    }

    @Test
    void voidReleasesUncapturedExposureAndRequiresReasonAndActor() {
        CardAuthorizationHoldLedger ledger = ledger();
        reserve(ledger, "tx-001", "100.00", "AUTH-001");

        AuthorizationHold voided = ledger.voidAuthorization(
                "tx-001", "ops-77", "Merchant cancelled the order");
        AuthorizationHold repeated = ledger.voidAuthorization(
                "tx-001", "ops-77", "Merchant cancelled the order");

        assertEquals(HoldStatus.VOIDED, voided.status());
        assertEquals(money("0.00"), voided.remainingAmount());
        assertEquals(voided, repeated);
        assertEquals(money("0.00"), ledger.outstandingExposure("card-001"));
        assertEquals(2, ledger.auditTrail().size());
        assertThrows(IllegalArgumentException.class,
                () -> ledger.voidAuthorization("tx-001", " ", "reason"));
    }

    @Test
    void cannotVoidCapturedAuthorization() {
        CardAuthorizationHoldLedger ledger = ledger();
        reserve(ledger, "tx-001", "100.00", "AUTH-001");
        ledger.capture("tx-001", "capture-001", money("10.00"));

        assertThrows(HoldConflictException.class, () -> ledger.voidAuthorization(
                "tx-001", "ops-77", "Cancel remainder"));
        assertEquals(HoldStatus.PARTIALLY_CAPTURED, ledger.find("tx-001").status());
        assertEquals(money("100.00"), ledger.outstandingExposure("card-001"));
    }

    @Test
    void expiryReleasesOpenAmountAndKeepsCapturedExposure() {
        CardAuthorizationHoldLedger ledger = ledger();
        reserve(ledger, "tx-open", "100.00", "AUTH-OPEN");
        reserve(ledger, "tx-partial", "80.00", "AUTH-PARTIAL");
        ledger.capture("tx-partial", "capture-partial", money("30.00"));

        List<AuthorizationHold> expired = ledger.expireDue(NOW.plusSeconds(600));

        assertEquals(2, expired.size());
        assertEquals(HoldStatus.EXPIRED, ledger.find("tx-open").status());
        assertEquals(money("0.00"), ledger.find("tx-open").remainingAmount());
        assertEquals(
                HoldStatus.EXPIRED_WITH_CAPTURE,
                ledger.find("tx-partial").status());
        assertEquals(money("30.00"), ledger.find("tx-partial").capturedAmount());
        assertEquals(money("0.00"), ledger.find("tx-partial").remainingAmount());
        assertEquals(money("30.00"), ledger.outstandingExposure("card-001"));
        assertEquals(List.of(), ledger.expireDue(NOW.plusSeconds(601)));
    }

    @Test
    void expirationIsInclusiveAtExpiryInstantAndDoesNotPrematurelyExpire() {
        CardAuthorizationHoldLedger ledger = ledger();
        reserve(ledger, "tx-001", "100.00", "AUTH-001");

        assertEquals(List.of(), ledger.expireDue(NOW.plusSeconds(599)));
        assertEquals(HoldStatus.OPEN, ledger.find("tx-001").status());
        assertEquals(1, ledger.expireDue(NOW.plusSeconds(600)).size());
        assertEquals(HoldStatus.EXPIRED, ledger.find("tx-001").status());
    }

    @Test
    void cardExposureCombinesUncapturedHoldsAndPostedCaptures() {
        CardAuthorizationHoldLedger ledger = ledger();
        reserve(ledger, "tx-001", "100.00", "AUTH-001");
        reserve(ledger, "tx-002", "70.00", "AUTH-002");
        ledger.capture("tx-001", "capture-001", money("40.00"));

        assertEquals(money("170.00"), ledger.outstandingExposure("card-001"));
        assertEquals(money("30.00"),
                ledger.availableCredit("card-001", money("200.00")));
        assertEquals(money("0.00"),
                ledger.availableCredit("card-001", money("100.00")));
        assertEquals(money("0.00"), ledger.outstandingExposure("card-other"));
    }

    @Test
    void listCaptureAndSnapshotOutputsAreStableAndTokenFree() {
        CardAuthorizationHoldLedger ledger = ledger();
        reserve(ledger, "tx-z", "25.00", "AUTH-Z");
        reserve(ledger, "tx-a", "35.00", "AUTH-A");
        ledger.capture("tx-a", "capture-z", money("5.00"));
        ledger.capture("tx-a", "capture-a", money("10.00"));

        List<AuthorizationHold> holds = ledger.listByCard("card-001");
        List<CaptureReceipt> captures = ledger.captures("tx-a");
        Map<String, Object> snapshot = ledger.exportSnapshot();

        assertEquals(List.of("tx-a", "tx-z"),
                holds.stream().map(AuthorizationHold::transactionId).toList());
        assertEquals(List.of("capture-a", "capture-z"),
                captures.stream().map(CaptureReceipt::captureId).toList());
        assertEquals("1.0", snapshot.get("schemaVersion"));
        assertEquals(2, ((List<?>) snapshot.get("holds")).size());
        assertEquals(2, ((List<?>) snapshot.get("captures")).size());
        assertFalse(snapshot.toString().contains("secret-token"));
    }

    @Test
    void summaryReportsAmountsByLifecycleAndAuditDigest() {
        CardAuthorizationHoldLedger ledger = ledger();
        reserve(ledger, "tx-open", "100.00", "AUTH-OPEN");
        reserve(ledger, "tx-captured", "50.00", "AUTH-CAPTURED");
        reserve(ledger, "tx-void", "25.00", "AUTH-VOID");
        ledger.capture("tx-captured", "capture-001", money("50.00"));
        ledger.voidAuthorization("tx-void", "ops-1", "Duplicate order");

        CardAuthorizationHoldLedger.HoldSummary summary = ledger.summarize();

        assertEquals(3, summary.authorizationCount());
        assertEquals(1, summary.captureCount());
        assertEquals(money("175.00"), summary.totalAuthorized());
        assertEquals(money("50.00"), summary.totalCaptured());
        assertEquals(money("150.00"), summary.activeExposure());
        assertEquals(1, summary.statusCounts().get("OPEN"));
        assertEquals(1, summary.statusCounts().get("CAPTURED"));
        assertEquals(1, summary.statusCounts().get("VOIDED"));
        assertEquals(5, summary.auditEventCount());
        assertEquals(64, summary.auditDigest().length());
    }

    @Test
    void verifiesHashChainedAuditAfterAllLifecycleOperations() {
        CardAuthorizationHoldLedger ledger = ledger();
        reserve(ledger, "tx-capture", "100.00", "AUTH-CAPTURE");
        reserve(ledger, "tx-void", "10.00", "AUTH-VOID");
        ledger.capture("tx-capture", "capture-001", money("100.00"));
        ledger.voidAuthorization("tx-void", "ops-77", "Order cancelled");

        List<CardAuthorizationHoldLedger.HoldAuditEntry> audit =
                ledger.auditTrail();

        assertTrue(ledger.verifyAudit());
        assertEquals(4, audit.size());
        assertEquals("0".repeat(64), audit.get(0).previousDigest());
        assertEquals(audit.get(0).digest(), audit.get(1).previousDigest());
        assertEquals(audit.get(1).digest(), audit.get(2).previousDigest());
        assertEquals(audit.get(2).digest(), audit.get(3).previousDigest());
    }

    @Test
    void concurrentCapturesCannotExceedAuthorizedAmount() throws Exception {
        CardAuthorizationHoldLedger ledger = ledger();
        reserve(ledger, "tx-concurrent", "50.00", "AUTH-CONCURRENT");
        int attempts = 100;
        AtomicInteger applied = new AtomicInteger();
        ConcurrentLinkedQueue<Throwable> unexpected = new ConcurrentLinkedQueue<>();
        ExecutorService executor = Executors.newFixedThreadPool(16);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int index = 0; index < attempts; index++) {
            int current = index;
            futures.add(executor.submit(() -> {
                try {
                    start.await();
                    ledger.capture(
                            "tx-concurrent",
                            "capture-" + current,
                            money("1.00"));
                    applied.incrementAndGet();
                } catch (HoldConflictException expected) {
                    assertTrue(expected.getMessage().contains("excede")
                            || expected.getMessage().contains("saldo capturável"));
                } catch (Throwable failure) {
                    unexpected.add(failure);
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> future : futures) {
            future.get(10, TimeUnit.SECONDS);
        }
        executor.shutdown();

        assertTrue(unexpected.isEmpty(), unexpected.toString());
        assertEquals(50, applied.get());
        assertEquals(HoldStatus.CAPTURED, ledger.find("tx-concurrent").status());
        assertEquals(money("50.00"), ledger.find("tx-concurrent").capturedAmount());
        assertEquals(51, ledger.auditTrail().size());
        assertTrue(ledger.verifyAudit());
    }

    @Test
    void concurrentDuplicateReservationsProduceOneHold() throws Exception {
        CardAuthorizationHoldLedger ledger = ledger();
        RiskAuthorizationRequest request = request("tx-duplicate", "25.00");
        AuthorizationResult result = result(
                "tx-duplicate", AuthorizationOutcome.AUTHORIZED, "AUTH-DUPLICATE");
        ExecutorService executor = Executors.newFixedThreadPool(12);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int index = 0; index < 48; index++) {
            futures.add(executor.submit(() -> {
                start.await();
                ledger.reserve(
                        "card-001",
                        request,
                        result,
                        NOW.plusSeconds(600));
                return null;
            }));
        }
        start.countDown();
        for (Future<?> future : futures) {
            future.get(10, TimeUnit.SECONDS);
        }
        executor.shutdown();

        assertEquals(1, ledger.listByCard("card-001").size());
        assertEquals(1, ledger.auditTrail().size());
        assertEquals(money("25.00"), ledger.outstandingExposure("card-001"));
    }

    @Test
    void processesTenThousandAuthorizationsAndCapturesWithoutMoneyDrift() {
        CardAuthorizationHoldLedger ledger = ledger();
        int count = 10_000;
        for (int index = 0; index < count; index++) {
            String transactionId = "tx-volume-" + index;
            ledger.reserve(
                    "card-volume",
                    request(transactionId, "0.03"),
                    result(
                            transactionId,
                            AuthorizationOutcome.AUTHORIZED,
                            "AUTH-VOLUME-" + index),
                    NOW.plusSeconds(600));
        }
        for (int index = 0; index < count; index++) {
            ledger.capture(
                    "tx-volume-" + index,
                    "capture-volume-" + index,
                    money("0.01"));
        }

        CardAuthorizationHoldLedger.HoldSummary summary = ledger.summarize();

        assertEquals(count, summary.authorizationCount());
        assertEquals(count, summary.captureCount());
        assertEquals(money("300.00"), summary.totalAuthorized());
        assertEquals(money("100.00"), summary.totalCaptured());
        assertEquals(money("300.00"), summary.activeExposure());
        assertEquals(count * 2, summary.auditEventCount());
        assertTrue(ledger.verifyAudit());
    }

    @Test
    void emptyLedgerProvidesZeroExposureAndValidAudit() {
        CardAuthorizationHoldLedger ledger = ledger();
        CardAuthorizationHoldLedger.HoldSummary summary = ledger.summarize();

        assertEquals(0, summary.authorizationCount());
        assertEquals(0, summary.captureCount());
        assertEquals(money("0.00"), summary.totalAuthorized());
        assertEquals(money("0.00"), summary.totalCaptured());
        assertEquals(money("0.00"), summary.activeExposure());
        assertEquals("0".repeat(64), summary.auditDigest());
        assertTrue(ledger.verifyAudit());
        assertNull(ledger.find("tx-missing"));
        assertEquals(List.of(), ledger.listByCard("card-missing"));
        assertFalse(summary.statusCounts().containsKey("OPEN"));
    }

    private CardAuthorizationHoldLedger ledger() {
        return new CardAuthorizationHoldLedger(CLOCK, 20_000);
    }

    private void reserve(
            CardAuthorizationHoldLedger ledger,
            String transactionId,
            String amount,
            String authorizationCode) {
        ledger.reserve(
                "card-001",
                request(transactionId, amount),
                result(
                        transactionId,
                        AuthorizationOutcome.AUTHORIZED,
                        authorizationCode),
                NOW.plusSeconds(600));
    }

    private RiskAuthorizationRequest request(
            String transactionId,
            String amount) {
        return new RiskAuthorizationRequest(
                transactionId,
                "secret-token",
                money(amount),
                "5411");
    }

    private AuthorizationResult result(
            String transactionId,
            AuthorizationOutcome outcome,
            String authorizationCode) {
        return new AuthorizationResult(
                transactionId,
                outcome,
                outcome == AuthorizationOutcome.AUTHORIZED
                        ? "APPROVED"
                        : "NOT_APPROVED",
                authorizationCode,
                new BigDecimal("0.10"),
                outcome == AuthorizationOutcome.AUTHORIZED
                        ? RiskDecision.APPROVE
                        : outcome == AuthorizationOutcome.MANUAL_REVIEW
                                ? RiskDecision.REVIEW
                                : RiskDecision.DECLINE,
                "CLEAR",
                List.of(),
                List.of(),
                List.of(new AuthorizationTransition(
                        AuthorizationStage.NETWORK_PENDING,
                        outcome == AuthorizationOutcome.AUTHORIZED
                                ? AuthorizationStage.AUTHORIZED
                                : outcome == AuthorizationOutcome.MANUAL_REVIEW
                                        ? AuthorizationStage.RISK_REVIEW
                                        : AuthorizationStage.RISK_DECLINED,
                        "TEST",
                        NOW)));
    }

    private BigDecimal money(String amount) {
        return new BigDecimal(amount);
    }
}

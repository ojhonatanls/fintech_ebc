// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.credit.auth;

import br.com.ebc.credit.auth.CardRiskAuthorizationOrchestrator.AuthorizationOutcome;
import br.com.ebc.credit.auth.CardRiskAuthorizationOrchestrator.AuthorizationResult;
import br.com.ebc.credit.auth.CardRiskAuthorizationOrchestrator.RiskAuthorizationRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.locks.ReentrantLock;

public final class CardAuthorizationHoldLedger {

    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final int MAXIMUM_HOLDS = 100_000;
    private static final int MAXIMUM_CAPTURES_PER_HOLD = 10_000;
    private static final int MAXIMUM_CAPTURES = 1_000_000;
    private static final int MAXIMUM_REASON_LENGTH = 256;
    private static final String ZERO_DIGEST = "0".repeat(64);

    private final Clock clock;
    private final int maximumHolds;
    private final Map<String, HoldState> holds = new LinkedHashMap<>();
    private final Map<String, String> transactionByAuthorizationCode =
            new LinkedHashMap<>();
    private final Map<String, CaptureReceipt> captures = new LinkedHashMap<>();
    private final List<HoldAuditEntry> audit = new ArrayList<>();
    private final ReentrantLock lock = new ReentrantLock();

    public CardAuthorizationHoldLedger() {
        this(Clock.systemUTC(), MAXIMUM_HOLDS);
    }

    public CardAuthorizationHoldLedger(Clock clock, int maximumHolds) {
        this.clock = Objects.requireNonNull(clock, "clock");
        if (maximumHolds < 1 || maximumHolds > MAXIMUM_HOLDS) {
            throw new IllegalArgumentException(
                    "maximumHolds deve estar entre um e cem mil.");
        }
        this.maximumHolds = maximumHolds;
    }

    public AuthorizationHold reserve(
            String cardId,
            RiskAuthorizationRequest request,
            AuthorizationResult result,
            Instant expiresAt) {
        String normalizedCardId = requiredText(cardId, "cardId");
        ValidatedAuthorization authorization = validateAuthorization(
                request,
                result,
                expiresAt);
        lock.lock();
        try {
            HoldState current = holds.get(authorization.transactionId);
            if (current != null) {
                if (!sameAuthorization(current, normalizedCardId, authorization)) {
                    throw new HoldConflictException(
                            "A transação já possui uma reserva incompatível.");
                }
                return snapshot(current);
            }
            String codeOwner = transactionByAuthorizationCode.get(
                    authorization.authorizationCode);
            if (codeOwner != null
                    && !codeOwner.equals(authorization.transactionId)) {
                throw new HoldConflictException(
                        "O código de autorização já está vinculado a outra transação.");
            }
            if (holds.size() >= maximumHolds) {
                throw new IllegalStateException(
                        "A capacidade do ledger de autorizações foi atingida.");
            }
            HoldState created = new HoldState(
                    authorization.transactionId,
                    normalizedCardId,
                    authorization.authorizationCode,
                    authorization.amount,
                    ZERO,
                    authorization.expiresAt,
                    HoldStatus.OPEN,
                    1,
                    0);
            holds.put(created.transactionId, created);
            transactionByAuthorizationCode.put(
                    created.authorizationCode,
                    created.transactionId);
            recordAudit(
                    HoldAction.RESERVED,
                    created,
                    null,
                    created.authorizedAmount,
                    null);
            return snapshot(created);
        } finally {
            lock.unlock();
        }
    }

    public CaptureReceipt capture(
            String transactionId,
            String captureId,
            BigDecimal amount) {
        String normalizedTransactionId = requiredText(
                transactionId,
                "transactionId");
        String normalizedCaptureId = requiredText(captureId, "captureId");
        BigDecimal normalizedAmount = positiveMoney(amount, "amount");
        lock.lock();
        try {
            CaptureReceipt priorCapture = captures.get(normalizedCaptureId);
            if (priorCapture != null) {
                if (!priorCapture.transactionId.equals(normalizedTransactionId)
                        || priorCapture.amount.compareTo(normalizedAmount) != 0) {
                    throw new HoldConflictException(
                            "O identificador de captura já foi utilizado.");
                }
                return priorCapture;
            }
            HoldState hold = requiredHold(normalizedTransactionId);
            requireActive(hold);
            Instant capturedAt = clock.instant();
            if (!hold.expiresAt.isAfter(capturedAt)) {
                throw new HoldConflictException(
                        "A reserva expirou antes da captura.");
            }
            if (hold.captureCount >= MAXIMUM_CAPTURES_PER_HOLD) {
                throw new IllegalStateException(
                        "A reserva atingiu o limite de capturas parciais.");
            }
            if (captures.size() >= MAXIMUM_CAPTURES) {
                throw new IllegalStateException(
                        "A capacidade de recibos de captura foi atingida.");
            }
            BigDecimal remaining = remainingAmount(hold);
            if (normalizedAmount.compareTo(remaining) > 0) {
                throw new HoldConflictException(
                        "A captura excede o valor ainda autorizado.");
            }
            BigDecimal nextCaptured = hold.capturedAmount.add(normalizedAmount)
                    .setScale(2, RoundingMode.UNNECESSARY);
            HoldStatus nextStatus = nextCaptured.compareTo(hold.authorizedAmount) == 0
                    ? HoldStatus.CAPTURED
                    : HoldStatus.PARTIALLY_CAPTURED;
            CaptureReceipt receipt = new CaptureReceipt(
                    normalizedCaptureId,
                    hold.transactionId,
                    hold.cardId,
                    normalizedAmount,
                    nextCaptured,
                    remainingAmount(hold).subtract(normalizedAmount)
                            .setScale(2, RoundingMode.UNNECESSARY),
                    nextStatus,
                    capturedAt);
            hold.capturedAmount = nextCaptured;
            hold.status = nextStatus;
            hold.version++;
            hold.captureCount++;
            captures.put(normalizedCaptureId, receipt);
            recordAudit(
                    HoldAction.CAPTURED,
                    hold,
                    normalizedCaptureId,
                    normalizedAmount,
                    null);
            return receipt;
        } finally {
            lock.unlock();
        }
    }

    public AuthorizationHold voidAuthorization(
            String transactionId,
            String actorId,
            String reason) {
        String normalizedTransactionId = requiredText(
                transactionId,
                "transactionId");
        String actor = requiredText(actorId, "actorId");
        String normalizedReason = requiredReason(reason);
        lock.lock();
        try {
            HoldState hold = requiredHold(normalizedTransactionId);
            if (hold.status == HoldStatus.VOIDED) {
                return snapshot(hold);
            }
            if (hold.status == HoldStatus.EXPIRED
                    || hold.status == HoldStatus.EXPIRED_WITH_CAPTURE
                    || hold.status == HoldStatus.CAPTURED) {
                throw new HoldConflictException(
                        "A reserva não pode ser cancelada no estado atual.");
            }
            if (hold.capturedAmount.signum() > 0) {
                throw new HoldConflictException(
                        "Capturas realizadas não podem ser anuladas pelo cancelamento do hold.");
            }
            hold.status = HoldStatus.VOIDED;
            hold.version++;
            recordAudit(
                    HoldAction.VOIDED,
                    hold,
                    actor,
                    ZERO,
                    normalizedReason);
            return snapshot(hold);
        } finally {
            lock.unlock();
        }
    }

    public List<AuthorizationHold> expireDue() {
        return expireDue(clock.instant());
    }

    public List<AuthorizationHold> expireDue(Instant asOf) {
        Objects.requireNonNull(asOf, "asOf");
        lock.lock();
        try {
            List<HoldState> due = holds.values().stream()
                    .filter(this::isActive)
                    .filter(hold -> !hold.expiresAt.isAfter(asOf))
                    .sorted(Comparator.comparing(hold -> hold.expiresAt))
                    .toList();
            List<AuthorizationHold> expired = new ArrayList<>(due.size());
            for (HoldState hold : due) {
                hold.status = hold.capturedAmount.signum() == 0
                        ? HoldStatus.EXPIRED
                        : HoldStatus.EXPIRED_WITH_CAPTURE;
                hold.version++;
                recordAudit(
                        HoldAction.EXPIRED,
                        hold,
                        "expiry-monitor",
                        remainingAmount(hold),
                        null);
                expired.add(snapshot(hold));
            }
            return List.copyOf(expired);
        } finally {
            lock.unlock();
        }
    }

    public AuthorizationHold find(String transactionId) {
        String normalizedTransactionId = requiredText(
                transactionId,
                "transactionId");
        lock.lock();
        try {
            HoldState hold = holds.get(normalizedTransactionId);
            return hold == null ? null : snapshot(hold);
        } finally {
            lock.unlock();
        }
    }

    public List<AuthorizationHold> listByCard(String cardId) {
        String normalizedCardId = requiredText(cardId, "cardId");
        lock.lock();
        try {
            return holds.values().stream()
                    .filter(hold -> hold.cardId.equals(normalizedCardId))
                    .sorted(Comparator.comparing(hold -> hold.transactionId))
                    .map(this::snapshot)
                    .toList();
        } finally {
            lock.unlock();
        }
    }

    public List<CaptureReceipt> captures(String transactionId) {
        String normalizedTransactionId = requiredText(
                transactionId,
                "transactionId");
        lock.lock();
        try {
            return captures.values().stream()
                    .filter(capture -> capture.transactionId.equals(
                            normalizedTransactionId))
                    .sorted(Comparator.comparing(CaptureReceipt::capturedAt)
                            .thenComparing(CaptureReceipt::captureId))
                    .toList();
        } finally {
            lock.unlock();
        }
    }

    public BigDecimal outstandingExposure(String cardId) {
        String normalizedCardId = requiredText(cardId, "cardId");
        lock.lock();
        try {
            BigDecimal exposure = ZERO;
            for (HoldState hold : holds.values()) {
                if (hold.cardId.equals(normalizedCardId)) {
                    exposure = exposure.add(exposureFor(hold))
                            .setScale(2, RoundingMode.UNNECESSARY);
                }
            }
            return exposure;
        } finally {
            lock.unlock();
        }
    }

    public BigDecimal availableCredit(String cardId, BigDecimal creditLimit) {
        BigDecimal normalizedLimit = nonNegativeMoney(creditLimit, "creditLimit");
        lock.lock();
        try {
            BigDecimal available = normalizedLimit.subtract(
                    outstandingExposure(requiredText(cardId, "cardId")));
            return available.max(ZERO).setScale(2, RoundingMode.UNNECESSARY);
        } finally {
            lock.unlock();
        }
    }

    public List<HoldAuditEntry> auditTrail() {
        lock.lock();
        try {
            return List.copyOf(audit);
        } finally {
            lock.unlock();
        }
    }

    public boolean verifyAudit() {
        lock.lock();
        try {
            String previous = ZERO_DIGEST;
            for (int index = 0; index < audit.size(); index++) {
                HoldAuditEntry entry = audit.get(index);
                if (entry.sequence != index + 1
                        || !entry.previousDigest.equals(previous)
                        || !entry.digest.equals(auditDigest(
                                entry.sequence,
                                entry.action,
                                entry.transactionId,
                                entry.authorizationCode,
                                entry.referenceId,
                                entry.amount,
                                entry.status,
                                entry.actorId,
                                entry.reason,
                                entry.occurredAt,
                                previous))) {
                    return false;
                }
                previous = entry.digest;
            }
            return true;
        } finally {
            lock.unlock();
        }
    }

    public HoldSummary summarize() {
        lock.lock();
        try {
            Map<String, Integer> statusCounts = new TreeMap<>();
            BigDecimal authorized = ZERO;
            BigDecimal captured = ZERO;
            BigDecimal activeExposure = ZERO;
            for (HoldState hold : holds.values()) {
                statusCounts.merge(hold.status.name(), 1, Integer::sum);
                authorized = authorized.add(hold.authorizedAmount);
                captured = captured.add(hold.capturedAmount);
                activeExposure = activeExposure.add(exposureFor(hold));
            }
            return new HoldSummary(
                    holds.size(),
                    captures.size(),
                    authorized.setScale(2, RoundingMode.UNNECESSARY),
                    captured.setScale(2, RoundingMode.UNNECESSARY),
                    activeExposure.setScale(2, RoundingMode.UNNECESSARY),
                    statusCounts,
                    audit.size(),
                    audit.isEmpty()
                            ? ZERO_DIGEST
                            : audit.get(audit.size() - 1).digest);
        } finally {
            lock.unlock();
        }
    }

    public Map<String, Object> exportSnapshot() {
        lock.lock();
        try {
            List<Map<String, Object>> holdRows = holds.values().stream()
                    .sorted(Comparator.comparing(hold -> hold.transactionId))
                    .map(this::snapshot)
                    .map(AuthorizationHold::asMap)
                    .toList();
            List<Map<String, Object>> captureRows = captures.values().stream()
                    .sorted(Comparator.comparing(CaptureReceipt::captureId))
                    .map(CaptureReceipt::asMap)
                    .toList();
            List<Map<String, Object>> auditRows = audit.stream()
                    .map(HoldAuditEntry::asMap)
                    .toList();
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("schemaVersion", "1.0");
            result.put("summary", summarize().asMap());
            result.put("holds", holdRows);
            result.put("captures", captureRows);
            result.put("audit", auditRows);
            return Collections.unmodifiableMap(result);
        } finally {
            lock.unlock();
        }
    }

    private ValidatedAuthorization validateAuthorization(
            RiskAuthorizationRequest request,
            AuthorizationResult result,
            Instant expiresAt) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(result, "result");
        String transactionId = requiredText(
                request.transactionId(),
                "transactionId");
        if (!transactionId.equals(requiredText(
                result.transactionId(),
                "result.transactionId"))) {
            throw new IllegalArgumentException(
                    "A autorização pertence a outra transação.");
        }
        if (result.outcome() != AuthorizationOutcome.AUTHORIZED) {
            throw new IllegalArgumentException(
                    "Somente autorizações aprovadas podem reservar saldo.");
        }
        if (result.requiresManualReview()
                || result.riskDecision()
                        != CardRiskAuthorizationOrchestrator.RiskDecision.APPROVE
                || result.finalStage()
                        != CardRiskAuthorizationOrchestrator.AuthorizationStage.AUTHORIZED) {
            throw new IllegalArgumentException(
                    "A trilha de decisão não confirma uma autorização concluída.");
        }
        String authorizationCode = requiredText(
                result.authorizationCode(),
                "authorizationCode");
        BigDecimal amount = positiveMoney(request.amount(), "amount");
        Objects.requireNonNull(expiresAt, "expiresAt");
        if (!expiresAt.isAfter(clock.instant())) {
            throw new IllegalArgumentException(
                    "A expiração da reserva deve estar no futuro.");
        }
        return new ValidatedAuthorization(
                transactionId,
                authorizationCode,
                amount,
                expiresAt);
    }

    private boolean sameAuthorization(
            HoldState current,
            String cardId,
            ValidatedAuthorization candidate) {
        return current.cardId.equals(cardId)
                && current.authorizationCode.equals(candidate.authorizationCode)
                && current.authorizedAmount.compareTo(candidate.amount) == 0
                && current.expiresAt.equals(candidate.expiresAt);
    }

    private HoldState requiredHold(String transactionId) {
        HoldState hold = holds.get(transactionId);
        if (hold == null) {
            throw new IllegalArgumentException(
                    "A autorização não foi encontrada no ledger.");
        }
        return hold;
    }

    private void requireActive(HoldState hold) {
        if (!isActive(hold)) {
            throw new HoldConflictException(
                    "A autorização não possui saldo capturável.");
        }
    }

    private boolean isActive(HoldState hold) {
        return hold.status == HoldStatus.OPEN
                || hold.status == HoldStatus.PARTIALLY_CAPTURED;
    }

    private BigDecimal remainingAmount(HoldState hold) {
        return hold.authorizedAmount.subtract(hold.capturedAmount)
                .setScale(2, RoundingMode.UNNECESSARY);
    }

    private BigDecimal exposureFor(HoldState hold) {
        return hold.capturedAmount.add(activeExposureFor(hold))
                .setScale(2, RoundingMode.UNNECESSARY);
    }

    private BigDecimal activeExposureFor(HoldState hold) {
        return isActive(hold) ? remainingAmount(hold) : ZERO;
    }

    private AuthorizationHold snapshot(HoldState hold) {
        return new AuthorizationHold(
                hold.transactionId,
                hold.cardId,
                hold.authorizationCode,
                hold.authorizedAmount,
                hold.capturedAmount,
                activeExposureFor(hold),
                hold.expiresAt,
                hold.status,
                hold.version,
                hold.captureCount);
    }

    private void recordAudit(
            HoldAction action,
            HoldState hold,
            String referenceId,
            BigDecimal amount,
            String reason) {
        int sequence = audit.size() + 1;
        Instant occurredAt = clock.instant();
        String previous = audit.isEmpty()
                ? ZERO_DIGEST
                : audit.get(audit.size() - 1).digest;
        String actorId = action == HoldAction.EXPIRED
                ? "expiry-monitor"
                : action == HoldAction.VOIDED ? referenceId : "card-network";
        String digest = auditDigest(
                sequence,
                action.name(),
                hold.transactionId,
                hold.authorizationCode,
                referenceId,
                amount,
                hold.status.name(),
                actorId,
                reason,
                occurredAt,
                previous);
        audit.add(new HoldAuditEntry(
                sequence,
                action.name(),
                hold.transactionId,
                hold.authorizationCode,
                referenceId,
                amount,
                hold.status.name(),
                actorId,
                reason,
                occurredAt,
                previous,
                digest));
    }

    private String auditDigest(
            int sequence,
            String action,
            String transactionId,
            String authorizationCode,
            String referenceId,
            BigDecimal amount,
            String status,
            String actorId,
            String reason,
            Instant occurredAt,
            String previousDigest) {
        return sha256(sequence + "\n"
                + action + "\n"
                + transactionId + "\n"
                + authorizationCode + "\n"
                + (referenceId == null ? "" : referenceId) + "\n"
                + amount.toPlainString() + "\n"
                + status + "\n"
                + (actorId == null ? "" : actorId) + "\n"
                + (reason == null ? "" : reason) + "\n"
                + occurredAt + "\n"
                + previousDigest);
    }

    private BigDecimal positiveMoney(BigDecimal value, String field) {
        BigDecimal amount = money(value, field);
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException(field + " deve ser positivo.");
        }
        return amount;
    }

    private BigDecimal nonNegativeMoney(BigDecimal value, String field) {
        BigDecimal amount = money(value, field);
        if (amount.signum() < 0) {
            throw new IllegalArgumentException(field + " não pode ser negativo.");
        }
        return amount;
    }

    private BigDecimal money(BigDecimal value, String field) {
        if (value == null || value.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException(
                    field + " deve ter precisão monetária válida.");
        }
        return value.setScale(2, RoundingMode.UNNECESSARY);
    }

    private String requiredText(String value, String field) {
        if (value == null || value.isBlank()
                || !value.equals(value.trim())
                || value.length() > MAXIMUM_REASON_LENGTH) {
            throw new IllegalArgumentException(
                    field + " deve ser um texto canônico.");
        }
        return value;
    }

    private String requiredReason(String reason) {
        return requiredText(reason, "reason");
    }

    private String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hexadecimal = new StringBuilder(digest.length * 2);
            for (byte item : digest) {
                hexadecimal.append(Character.forDigit((item >> 4) & 0x0f, 16));
                hexadecimal.append(Character.forDigit(item & 0x0f, 16));
            }
            return hexadecimal.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "SHA-256 não está disponível.",
                    exception);
        }
    }

    private static final class HoldState {

        private final String transactionId;
        private final String cardId;
        private final String authorizationCode;
        private final BigDecimal authorizedAmount;
        private BigDecimal capturedAmount;
        private final Instant expiresAt;
        private HoldStatus status;
        private int version;
        private int captureCount;

        private HoldState(
                String transactionId,
                String cardId,
                String authorizationCode,
                BigDecimal authorizedAmount,
                BigDecimal capturedAmount,
                Instant expiresAt,
                HoldStatus status,
                int version,
                int captureCount) {
            this.transactionId = transactionId;
            this.cardId = cardId;
            this.authorizationCode = authorizationCode;
            this.authorizedAmount = authorizedAmount;
            this.capturedAmount = capturedAmount;
            this.expiresAt = expiresAt;
            this.status = status;
            this.version = version;
            this.captureCount = captureCount;
        }
    }

    private record ValidatedAuthorization(
            String transactionId,
            String authorizationCode,
            BigDecimal amount,
            Instant expiresAt) {
    }

    public enum HoldStatus {
        OPEN,
        PARTIALLY_CAPTURED,
        CAPTURED,
        VOIDED,
        EXPIRED,
        EXPIRED_WITH_CAPTURE
    }

    public enum HoldAction {
        RESERVED,
        CAPTURED,
        VOIDED,
        EXPIRED
    }

    public static final class HoldConflictException extends IllegalStateException {

        public HoldConflictException(String message) {
            super(message);
        }
    }

    public record AuthorizationHold(
            String transactionId,
            String cardId,
            String authorizationCode,
            BigDecimal authorizedAmount,
            BigDecimal capturedAmount,
            BigDecimal remainingAmount,
            Instant expiresAt,
            HoldStatus status,
            int version,
            int captureCount) {

        public Map<String, Object> asMap() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("transactionId", transactionId);
            result.put("cardId", cardId);
            result.put("authorizationCode", authorizationCode);
            result.put("authorizedAmount", authorizedAmount.toPlainString());
            result.put("capturedAmount", capturedAmount.toPlainString());
            result.put("remainingAmount", remainingAmount.toPlainString());
            result.put("expiresAt", expiresAt.toString());
            result.put("status", status.name());
            result.put("version", version);
            result.put("captureCount", captureCount);
            return Collections.unmodifiableMap(result);
        }
    }

    public record CaptureReceipt(
            String captureId,
            String transactionId,
            String cardId,
            BigDecimal amount,
            BigDecimal cumulativeCaptured,
            BigDecimal remainingAuthorized,
            HoldStatus status,
            Instant capturedAt) {

        public Map<String, Object> asMap() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("captureId", captureId);
            result.put("transactionId", transactionId);
            result.put("cardId", cardId);
            result.put("amount", amount.toPlainString());
            result.put("cumulativeCaptured", cumulativeCaptured.toPlainString());
            result.put("remainingAuthorized", remainingAuthorized.toPlainString());
            result.put("status", status.name());
            result.put("capturedAt", capturedAt.toString());
            return Collections.unmodifiableMap(result);
        }
    }

    public record HoldAuditEntry(
            int sequence,
            String action,
            String transactionId,
            String authorizationCode,
            String referenceId,
            BigDecimal amount,
            String status,
            String actorId,
            String reason,
            Instant occurredAt,
            String previousDigest,
            String digest) {

        public Map<String, Object> asMap() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("sequence", sequence);
            result.put("action", action);
            result.put("transactionId", transactionId);
            result.put("authorizationCode", authorizationCode);
            result.put("referenceId", referenceId);
            result.put("amount", amount.toPlainString());
            result.put("status", status);
            result.put("actorId", actorId);
            result.put("reason", reason);
            result.put("occurredAt", occurredAt.toString());
            result.put("previousDigest", previousDigest);
            result.put("digest", digest);
            return Collections.unmodifiableMap(result);
        }
    }

    public record HoldSummary(
            int authorizationCount,
            int captureCount,
            BigDecimal totalAuthorized,
            BigDecimal totalCaptured,
            BigDecimal activeExposure,
            Map<String, Integer> statusCounts,
            int auditEventCount,
            String auditDigest) {

        public HoldSummary {
            statusCounts = Collections.unmodifiableMap(
                    new TreeMap<>(statusCounts));
        }

        public Map<String, Object> asMap() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("authorizationCount", authorizationCount);
            result.put("captureCount", captureCount);
            result.put("totalAuthorized", totalAuthorized.toPlainString());
            result.put("totalCaptured", totalCaptured.toPlainString());
            result.put("activeExposure", activeExposure.toPlainString());
            result.put("statusCounts", statusCounts);
            result.put("auditEventCount", auditEventCount);
            result.put("auditDigest", auditDigest);
            return Collections.unmodifiableMap(result);
        }
    }
}

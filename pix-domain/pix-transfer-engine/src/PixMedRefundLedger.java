// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.pix.engine;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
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

public final class PixMedRefundLedger {

    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final String SCHEMA_VERSION = "1.0";
    private static final String EVENT_TYPE = "PIX_MED_REFUND_STATUS_V1";
    private static final int MAXIMUM_TRANSACTIONS = 100_000;
    private static final int MAXIMUM_REFUNDS_PER_TRANSACTION = 10_000;
    private static final String ZERO_DIGEST = "0".repeat(64);

    private final Map<String, OriginalState> originals = new LinkedHashMap<>();
    private final Map<String, RefundPosition> refunds = new LinkedHashMap<>();
    private final List<RefundAuditEntry> audit = new ArrayList<>();
    private final ReentrantLock lock = new ReentrantLock();

    public OriginalTransaction registerOriginal(
            String endToEndId,
            BigDecimal amount) {
        String normalizedId = requiredText(endToEndId, "endToEndId");
        BigDecimal normalizedAmount = positiveAmount(amount, "amount");
        lock.lock();
        try {
            OriginalState current = originals.get(normalizedId);
            if (current != null) {
                if (current.amount.compareTo(normalizedAmount) != 0) {
                    throw new RefundLedgerConflictException(
                            "A transação já foi registrada com outro valor original.");
                }
                return snapshot(current);
            }
            if (originals.size() >= MAXIMUM_TRANSACTIONS) {
                throw new IllegalStateException(
                        "A capacidade de transações MED foi atingida.");
            }
            OriginalState created = new OriginalState(
                    normalizedId,
                    normalizedAmount,
                    Instant.now());
            originals.put(normalizedId, created);
            recordAudit(
                    "ORIGINAL_REGISTERED",
                    normalizedId,
                    null,
                    normalizedAmount,
                    null);
            return snapshot(created);
        } finally {
            lock.unlock();
        }
    }

    public RefundPosition apply(
            PixMedRefundNotificationOrchestrator.RefundCaseResult result) {
        ValidatedRefund validated = validate(result);
        lock.lock();
        try {
            OriginalState original = originals.get(validated.transactionId);
            if (original == null) {
                throw new IllegalArgumentException(
                        "A transação original não foi registrada no ledger MED.");
            }
            RefundPosition current = refunds.get(validated.refundId);
            if (current != null) {
                if (!sameIdentity(current, validated)) {
                    throw new RefundLedgerConflictException(
                            "O identificador MED já pertence a outra devolução.");
                }
                if (current.sourceDigest.equals(validated.sourceDigest)) {
                    return current;
                }
                if (validated.statusSequence <= current.statusSequence
                        || !allowsTransition(current.status, validated.status)) {
                    throw new RefundLedgerConflictException(
                            "A atualização de status MED não é monotônica.");
                }
            } else if (original.refundCount >= MAXIMUM_REFUNDS_PER_TRANSACTION) {
                throw new IllegalStateException(
                        "A transação original atingiu o limite de devoluções.");
            }

            BigDecimal committedAfter = original.committedAmount;
            if (current != null
                    && current.status != PixMedRefundProcessor.RefundStatus.REJECTED) {
                committedAfter = committedAfter.subtract(current.amount);
            }
            if (validated.status != PixMedRefundProcessor.RefundStatus.REJECTED) {
                committedAfter = committedAfter.add(validated.amount);
            }
            committedAfter = committedAfter.setScale(2, RoundingMode.UNNECESSARY);
            if (committedAfter.compareTo(original.amount) > 0) {
                throw new RefundLedgerConflictException(
                        "O total devolvido ultrapassa o valor original.");
            }

            RefundPosition updated = new RefundPosition(
                    validated.refundId,
                    validated.transactionId,
                    validated.amount,
                    validated.reason,
                    validated.status,
                    validated.statusSequence,
                    validated.protocol,
                    validated.recipientId,
                    validated.sourceDigest,
                    validated.processedAt,
                    current == null ? 1 : current.version + 1);
            original.committedAmount = committedAfter;
            if (current != null
                    && current.status == PixMedRefundProcessor.RefundStatus.REJECTED) {
                original.rejectedAmount = original.rejectedAmount.subtract(
                        current.amount).setScale(2, RoundingMode.UNNECESSARY);
            }
            if (validated.status == PixMedRefundProcessor.RefundStatus.REJECTED) {
                original.rejectedAmount = original.rejectedAmount.add(
                        validated.amount).setScale(2, RoundingMode.UNNECESSARY);
            }
            if (current == null) {
                original.refundCount++;
            }
            refunds.put(updated.refundId, updated);
            recordAudit(
                    current == null ? "REFUND_RECORDED" : "REFUND_STATUS_UPDATED",
                    updated.transactionId,
                    updated.refundId,
                    updated.amount,
                    updated.status.name());
            return updated;
        } finally {
            lock.unlock();
        }
    }

    public OriginalTransaction findOriginal(String endToEndId) {
        String normalizedId = requiredText(endToEndId, "endToEndId");
        lock.lock();
        try {
            OriginalState state = originals.get(normalizedId);
            return state == null ? null : snapshot(state);
        } finally {
            lock.unlock();
        }
    }

    public RefundPosition findRefund(String refundId) {
        String normalizedId = requiredText(refundId, "refundId");
        lock.lock();
        try {
            return refunds.get(normalizedId);
        } finally {
            lock.unlock();
        }
    }

    public List<RefundPosition> listRefunds(String endToEndId) {
        String normalizedId = requiredText(endToEndId, "endToEndId");
        lock.lock();
        try {
            List<RefundPosition> result = new ArrayList<>();
            for (RefundPosition position : refunds.values()) {
                if (position.transactionId.equals(normalizedId)) {
                    result.add(position);
                }
            }
            result.sort(Comparator.comparing(RefundPosition::refundId));
            return List.copyOf(result);
        } finally {
            lock.unlock();
        }
    }

    public List<RefundAuditEntry> auditTrail() {
        lock.lock();
        try {
            return List.copyOf(audit);
        } finally {
            lock.unlock();
        }
    }

    public ReconciliationSummary summarize() {
        lock.lock();
        try {
            Map<String, Integer> statusCounts = new TreeMap<>();
            Map<String, Integer> reasonCounts = new TreeMap<>();
            BigDecimal originalAmount = ZERO;
            BigDecimal committed = ZERO;
            BigDecimal rejected = ZERO;
            for (OriginalState original : originals.values()) {
                originalAmount = originalAmount.add(original.amount);
                committed = committed.add(original.committedAmount);
                rejected = rejected.add(original.rejectedAmount);
            }
            for (RefundPosition refund : refunds.values()) {
                statusCounts.merge(refund.status.name(), 1, Integer::sum);
                reasonCounts.merge(refund.reason.name(), 1, Integer::sum);
            }
            return new ReconciliationSummary(
                    originals.size(),
                    refunds.size(),
                    originalAmount,
                    committed,
                    rejected,
                    originalAmount.subtract(committed),
                    statusCounts,
                    reasonCounts,
                    audit.size(),
                    audit.isEmpty() ? ZERO_DIGEST : audit.get(audit.size() - 1).digest);
        } finally {
            lock.unlock();
        }
    }

    public Map<String, Object> exportSnapshot() {
        lock.lock();
        try {
            List<Map<String, Object>> originalRows = originals.values().stream()
                    .sorted(Comparator.comparing(state -> state.endToEndId))
                    .map(state -> snapshot(state).asMap())
                    .toList();
            List<Map<String, Object>> refundRows = refunds.values().stream()
                    .sorted(Comparator.comparing(RefundPosition::refundId))
                    .map(RefundPosition::asMap)
                    .toList();
            List<Map<String, Object>> auditRows = audit.stream()
                    .map(RefundAuditEntry::asMap)
                    .toList();
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("schemaVersion", SCHEMA_VERSION);
            result.put("summary", summarize().asMap());
            result.put("originals", originalRows);
            result.put("refunds", refundRows);
            result.put("audit", auditRows);
            return Collections.unmodifiableMap(result);
        } finally {
            lock.unlock();
        }
    }

    public boolean verifyAudit() {
        lock.lock();
        try {
            String previous = ZERO_DIGEST;
            for (int index = 0; index < audit.size(); index++) {
                RefundAuditEntry entry = audit.get(index);
                if (entry.sequence != index + 1
                        || !entry.previousDigest.equals(previous)
                        || !entry.digest.equals(auditDigest(
                                entry.sequence,
                                entry.action,
                                entry.transactionId,
                                entry.refundId,
                                entry.amount,
                                entry.status,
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

    private ValidatedRefund validate(
            PixMedRefundNotificationOrchestrator.RefundCaseResult result) {
        Objects.requireNonNull(result, "result");
        String refundId = requiredText(result.refundId(), "refundId");
        String transactionId = requiredText(
                result.originalEndToEndId(),
                "originalEndToEndId");
        BigDecimal amount = positiveAmount(result.amount(), "refund amount");
        Objects.requireNonNull(result.reason(), "reason");
        Objects.requireNonNull(result.status(), "status");
        String recipientId = requiredText(result.recipientId(), "recipientId");
        PixMedRefundNotificationOrchestrator.RefundNotificationEvent event =
                Objects.requireNonNull(result.event(), "event");
        if (!SCHEMA_VERSION.equals(event.schemaVersion())
                || !EVENT_TYPE.equals(event.eventType())
                || !("pix-med-refund:" + refundId).equals(event.notificationId())
                || !recipientId.equals(event.recipientId())
                || event.statusSequence()
                        != PixMedRefundNotificationOrchestrator.statusSequence(
                                result.status())) {
            throw new IllegalArgumentException(
                    "O envelope da notificação MED não corresponde ao resultado.");
        }
        PixMedRefundNotificationOrchestrator.RefundNotificationPayload payload =
                event.payload();
        if (!"PIX_MED_REFUND_STATUS".equals(payload.event())
                || !transactionId.equals(payload.transactionId())
                || !refundId.equals(payload.refundId())
                || amount.compareTo(payload.amount()) != 0
                || result.status() != payload.status()
                || result.reason() != payload.reason()
                || !Objects.equals(result.protocol(), payload.protocol())) {
            throw new IllegalArgumentException(
                    "O payload da notificação MED não corresponde ao resultado.");
        }
        String expectedDigest = notificationDigest(event, payload);
        if (!expectedDigest.equals(event.sourceDigest())) {
            throw new IllegalArgumentException(
                    "O digest da notificação MED é inválido.");
        }
        return new ValidatedRefund(
                refundId,
                transactionId,
                amount,
                result.reason(),
                result.status(),
                event.statusSequence(),
                result.protocol(),
                recipientId,
                event.sourceDigest(),
                payload.processedAt());
    }

    private String notificationDigest(
            PixMedRefundNotificationOrchestrator.RefundNotificationEvent event,
            PixMedRefundNotificationOrchestrator.RefundNotificationPayload payload) {
        List<String> values = List.of(
                event.schemaVersion(),
                event.eventType(),
                event.notificationId(),
                event.recipientId(),
                String.join(",", event.channels()),
                event.priority(),
                payload.event(),
                payload.transactionId(),
                payload.refundId(),
                payload.amount().toPlainString(),
                payload.status().name(),
                payload.reason().name(),
                payload.protocol() == null ? "" : payload.protocol(),
                payload.processedAt().toString());
        StringBuilder canonical = new StringBuilder();
        for (String value : values) {
            canonical.append(value.getBytes(StandardCharsets.UTF_8).length)
                    .append(':')
                    .append(value)
                    .append('\n');
        }
        return sha256(canonical.toString());
    }

    private boolean sameIdentity(
            RefundPosition current,
            ValidatedRefund candidate) {
        return current.refundId.equals(candidate.refundId)
                && current.transactionId.equals(candidate.transactionId)
                && current.amount.compareTo(candidate.amount) == 0
                && current.reason == candidate.reason
                && current.recipientId.equals(candidate.recipientId);
    }

    private boolean allowsTransition(
            PixMedRefundProcessor.RefundStatus current,
            PixMedRefundProcessor.RefundStatus next) {
        if (current == next) {
            return false;
        }
        return switch (current) {
            case ACCEPTED -> next == PixMedRefundProcessor.RefundStatus.PROCESSING
                    || next == PixMedRefundProcessor.RefundStatus.REJECTED
                    || next == PixMedRefundProcessor.RefundStatus.COMPLETED;
            case PROCESSING -> next == PixMedRefundProcessor.RefundStatus.REJECTED
                    || next == PixMedRefundProcessor.RefundStatus.COMPLETED;
            case REJECTED, COMPLETED -> false;
        };
    }

    private OriginalTransaction snapshot(OriginalState state) {
        return new OriginalTransaction(
                state.endToEndId,
                state.amount,
                state.committedAmount,
                state.rejectedAmount,
                state.amount.subtract(state.committedAmount),
                state.refundCount,
                state.registeredAt);
    }

    private void recordAudit(
            String action,
            String transactionId,
            String refundId,
            BigDecimal amount,
            String status) {
        int sequence = audit.size() + 1;
        Instant occurredAt = Instant.now();
        String previous = audit.isEmpty()
                ? ZERO_DIGEST
                : audit.get(audit.size() - 1).digest;
        String digest = auditDigest(
                sequence,
                action,
                transactionId,
                refundId,
                amount,
                status,
                occurredAt,
                previous);
        audit.add(new RefundAuditEntry(
                sequence,
                action,
                transactionId,
                refundId,
                amount,
                status,
                occurredAt,
                previous,
                digest));
    }

    private String auditDigest(
            int sequence,
            String action,
            String transactionId,
            String refundId,
            BigDecimal amount,
            String status,
            Instant occurredAt,
            String previousDigest) {
        return sha256(sequence + "\n"
                + action + "\n"
                + transactionId + "\n"
                + (refundId == null ? "" : refundId) + "\n"
                + amount.toPlainString() + "\n"
                + (status == null ? "" : status) + "\n"
                + occurredAt + "\n"
                + previousDigest);
    }

    private BigDecimal positiveAmount(BigDecimal amount, String name) {
        Objects.requireNonNull(amount, name);
        if (amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException(
                    name + " deve ser positivo e ter no máximo duas casas decimais.");
        }
        return amount.setScale(2, RoundingMode.UNNECESSARY);
    }

    private String requiredText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " deve ser informado.");
        }
        return value.trim();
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
                    "O algoritmo de integridade SHA-256 não está disponível.",
                    exception);
        }
    }

    private static final class OriginalState {

        private final String endToEndId;
        private final BigDecimal amount;
        private final Instant registeredAt;
        private BigDecimal committedAmount = ZERO;
        private BigDecimal rejectedAmount = ZERO;
        private int refundCount;

        private OriginalState(
                String endToEndId,
                BigDecimal amount,
                Instant registeredAt) {
            this.endToEndId = endToEndId;
            this.amount = amount;
            this.registeredAt = registeredAt;
        }
    }

    private record ValidatedRefund(
            String refundId,
            String transactionId,
            BigDecimal amount,
            PixMedRefundProcessor.RefundReason reason,
            PixMedRefundProcessor.RefundStatus status,
            int statusSequence,
            String protocol,
            String recipientId,
            String sourceDigest,
            Instant processedAt) {
    }

    public static final class RefundLedgerConflictException
            extends IllegalStateException {

        public RefundLedgerConflictException(String message) {
            super(message);
        }
    }

    public record OriginalTransaction(
            String endToEndId,
            BigDecimal originalAmount,
            BigDecimal committedAmount,
            BigDecimal rejectedAmount,
            BigDecimal remainingAmount,
            int refundCount,
            Instant registeredAt) {

        public Map<String, Object> asMap() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("endToEndId", endToEndId);
            result.put("originalAmount", originalAmount.toPlainString());
            result.put("committedAmount", committedAmount.toPlainString());
            result.put("rejectedAmount", rejectedAmount.toPlainString());
            result.put("remainingAmount", remainingAmount.toPlainString());
            result.put("refundCount", refundCount);
            result.put("registeredAt", registeredAt.toString());
            return Collections.unmodifiableMap(result);
        }
    }

    public record RefundPosition(
            String refundId,
            String transactionId,
            BigDecimal amount,
            PixMedRefundProcessor.RefundReason reason,
            PixMedRefundProcessor.RefundStatus status,
            int statusSequence,
            String protocol,
            String recipientId,
            String sourceDigest,
            Instant updatedAt,
            int version) {

        public Map<String, Object> asMap() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("refundId", refundId);
            result.put("transactionId", transactionId);
            result.put("amount", amount.toPlainString());
            result.put("reason", reason.name());
            result.put("status", status.name());
            result.put("statusSequence", statusSequence);
            result.put("protocol", protocol);
            result.put("recipientId", recipientId);
            result.put("sourceDigest", sourceDigest);
            result.put("updatedAt", updatedAt.toString());
            result.put("version", version);
            return Collections.unmodifiableMap(result);
        }
    }

    public record RefundAuditEntry(
            int sequence,
            String action,
            String transactionId,
            String refundId,
            BigDecimal amount,
            String status,
            Instant occurredAt,
            String previousDigest,
            String digest) {

        public Map<String, Object> asMap() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("sequence", sequence);
            result.put("action", action);
            result.put("transactionId", transactionId);
            result.put("refundId", refundId);
            result.put("amount", amount.toPlainString());
            result.put("status", status);
            result.put("occurredAt", occurredAt.toString());
            result.put("previousDigest", previousDigest);
            result.put("digest", digest);
            return Collections.unmodifiableMap(result);
        }
    }

    public record ReconciliationSummary(
            int transactionCount,
            int refundCount,
            BigDecimal originalAmount,
            BigDecimal committedAmount,
            BigDecimal rejectedAmount,
            BigDecimal remainingAmount,
            Map<String, Integer> statusCounts,
            Map<String, Integer> reasonCounts,
            int auditEventCount,
            String auditDigest) {

        public ReconciliationSummary {
            statusCounts = Collections.unmodifiableMap(
                    new TreeMap<>(statusCounts));
            reasonCounts = Collections.unmodifiableMap(
                    new TreeMap<>(reasonCounts));
        }

        public Map<String, Object> asMap() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("transactionCount", transactionCount);
            result.put("refundCount", refundCount);
            result.put("originalAmount", originalAmount.toPlainString());
            result.put("committedAmount", committedAmount.toPlainString());
            result.put("rejectedAmount", rejectedAmount.toPlainString());
            result.put("remainingAmount", remainingAmount.toPlainString());
            result.put("statusCounts", statusCounts);
            result.put("reasonCounts", reasonCounts);
            result.put("auditEventCount", auditEventCount);
            result.put("auditDigest", auditDigest);
            return Collections.unmodifiableMap(result);
        }
    }
}

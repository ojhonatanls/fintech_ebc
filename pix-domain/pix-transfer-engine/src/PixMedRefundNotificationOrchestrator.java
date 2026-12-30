// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.pix.engine;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class PixMedRefundNotificationOrchestrator {

    public static final String SCHEMA_VERSION = "1.0";
    public static final String EVENT_TYPE = "PIX_MED_REFUND_STATUS_V1";

    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final int MAXIMUM_SUMMARY_SIZE = 50_000;

    private final PixMedRefundProcessor refundProcessor;
    private final Clock clock;

    public PixMedRefundNotificationOrchestrator(
            PixMedRefundProcessor refundProcessor) {
        this(refundProcessor, Clock.systemUTC());
    }

    public PixMedRefundNotificationOrchestrator(
            PixMedRefundProcessor refundProcessor,
            Clock clock) {
        this.refundProcessor = Objects.requireNonNull(
                refundProcessor,
                "O processador MED deve ser informado.");
        this.clock = Objects.requireNonNull(
                clock,
                "O relógio deve ser informado.");
    }

    public RefundCaseResult process(
            PixMedRefundProcessor.RefundRequest request,
            PixMedRefundProcessor.RefundGateway gateway,
            String recipientId) {
        return execute(request, gateway, recipientId, null);
    }

    public RefundCaseResult processAndPublish(
            PixMedRefundProcessor.RefundRequest request,
            PixMedRefundProcessor.RefundGateway gateway,
            String recipientId,
            NotificationPublisher publisher) {
        Objects.requireNonNull(
                publisher,
                "O publicador de notificações deve ser informado.");
        return execute(request, gateway, recipientId, publisher);
    }

    public RefundNotificationEvent createCompletedEvent(
            PixMedRefundProcessor.RefundCommand command,
            String protocol,
            String recipientId) {
        Objects.requireNonNull(command, "O comando MED deve ser informado.");
        String endToEndId = requiredText(
                command.originalEndToEndId(),
                "O EndToEndId original");
        String refundId = requiredText(
                command.refundId(),
                "O identificador da devolução");
        BigDecimal amount = positiveAmount(command.amount());
        PixMedRefundProcessor.RefundReason reason = Objects.requireNonNull(
                command.reason(),
                "O motivo MED deve ser informado.");
        Instant receivedAt = Objects.requireNonNull(
                command.receivedAt(),
                "O instante de recebimento deve ser informado.");
        String normalizedProtocol = requiredText(
                protocol,
                "O protocolo da devolução");
        String normalizedRecipient = requiredText(
                recipientId,
                "O destinatário da notificação");
        PixMedRefundProcessor.RefundCommand normalizedCommand =
                new PixMedRefundProcessor.RefundCommand(
                        endToEndId,
                        refundId,
                        amount,
                        reason,
                        receivedAt);
        PixMedRefundProcessor.RefundReceipt receipt =
                new PixMedRefundProcessor.RefundReceipt(
                        refundId,
                        amount,
                        PixMedRefundProcessor.RefundStatus.COMPLETED,
                        normalizedProtocol);
        return createEvent(
                normalizedCommand,
                receipt,
                normalizedRecipient,
                Instant.now(clock));
    }

    public RefundBatchSummary summarize(
            Collection<RefundCaseResult> results) {
        Objects.requireNonNull(results, "results");
        if (results.size() > MAXIMUM_SUMMARY_SIZE) {
            throw new IllegalArgumentException(
                    "O resumo excede o limite de devoluções permitido.");
        }
        Map<String, Integer> statusCounts = new TreeMap<>();
        Map<String, Integer> reasonCounts = new TreeMap<>();
        Map<String, Boolean> seenRefundIds = new LinkedHashMap<>();
        BigDecimal totalAmount = ZERO;
        int publishedCount = 0;
        int priorityCount = 0;
        for (RefundCaseResult result : results) {
            Objects.requireNonNull(result, "refund result");
            if (seenRefundIds.put(result.refundId(), Boolean.TRUE) != null) {
                throw new IllegalArgumentException(
                        "O resumo contém identificadores MED duplicados.");
            }
            statusCounts.merge(result.status().name(), 1, Integer::sum);
            reasonCounts.merge(result.reason().name(), 1, Integer::sum);
            totalAmount = totalAmount.add(result.amount()).setScale(
                    2, RoundingMode.UNNECESSARY);
            if (result.notificationPublished()) {
                publishedCount++;
            }
            if ("CRITICAL".equals(result.event().priority())) {
                priorityCount++;
            }
        }
        return new RefundBatchSummary(
                results.size(),
                totalAmount,
                statusCounts,
                reasonCounts,
                publishedCount,
                priorityCount);
    }

    private RefundCaseResult execute(
            PixMedRefundProcessor.RefundRequest request,
            PixMedRefundProcessor.RefundGateway gateway,
            String recipientId,
            NotificationPublisher publisher) {
        String normalizedRecipient = requiredText(
                recipientId,
                "O destinatário da notificação");
        PixMedRefundProcessor.RefundCommand command =
                refundProcessor.prepare(request);
        RefundTrace trace = new RefundTrace(clock);
        trace.move(RefundStage.VALIDATED, "SOLICITACAO_MED_VALIDADA");
        trace.move(RefundStage.SUBMISSION_STARTED, "ENVIO_MED_INICIADO");

        PixMedRefundProcessor.RefundReceipt receipt =
                refundProcessor.submit(command, gateway);
        RefundStage receiptStage = stageFor(receipt.status());
        trace.move(receiptStage, receipt.status().name());

        Instant occurredAt = Instant.now(clock);
        RefundNotificationEvent event = createEvent(
                command,
                receipt,
                normalizedRecipient,
                occurredAt);
        trace.move(RefundStage.EVENT_READY, "EVENTO_DE_NOTIFICACAO_PRONTO");
        boolean published = publisher != null;
        if (published) {
            publisher.publish(event);
            trace.move(RefundStage.EVENT_PUBLISHED, "EVENTO_PUBLICADO");
        }

        return new RefundCaseResult(
                command.refundId(),
                command.originalEndToEndId(),
                command.amount(),
                command.reason(),
                receipt.status(),
                receipt.protocol(),
                normalizedRecipient,
                event,
                trace.transitions(),
                published);
    }

    private RefundNotificationEvent createEvent(
            PixMedRefundProcessor.RefundCommand command,
            PixMedRefundProcessor.RefundReceipt receipt,
            String recipientId,
            Instant occurredAt) {
        List<String> channels = channelsFor(
                command.reason(),
                receipt.status(),
                command.amount());
        String priority = priorityFor(
                command.reason(),
                receipt.status(),
                command.amount());
        int statusSequence = statusSequence(receipt.status());
        String notificationId = "pix-med-refund:" + command.refundId();
        RefundNotificationPayload payload = new RefundNotificationPayload(
                "PIX_MED_REFUND_STATUS",
                command.originalEndToEndId(),
                command.refundId(),
                command.amount(),
                receipt.status(),
                command.reason(),
                receipt.protocol(),
                occurredAt);
        String digest = eventDigest(
                notificationId,
                recipientId,
                channels,
                priority,
                payload);
        return new RefundNotificationEvent(
                SCHEMA_VERSION,
                EVENT_TYPE,
                notificationId,
                recipientId,
                channels,
                priority,
                statusSequence,
                digest,
                payload);
    }

    public static int statusSequence(PixMedRefundProcessor.RefundStatus status) {
        Objects.requireNonNull(status, "O status MED deve ser informado.");
        return switch (status) {
            case ACCEPTED -> 1;
            case PROCESSING -> 2;
            case REJECTED, COMPLETED -> 3;
        };
    }

    private List<String> channelsFor(
            PixMedRefundProcessor.RefundReason reason,
            PixMedRefundProcessor.RefundStatus status,
            BigDecimal amount) {
        List<String> channels = new ArrayList<>();
        channels.add("push");
        if (status != PixMedRefundProcessor.RefundStatus.PROCESSING
                || reason == PixMedRefundProcessor.RefundReason.FRAUD) {
            channels.add("email");
        }
        if (reason == PixMedRefundProcessor.RefundReason.FRAUD
                || status == PixMedRefundProcessor.RefundStatus.REJECTED
                || amount.compareTo(new BigDecimal("5000.00")) >= 0) {
            channels.add("sms");
        }
        if (status == PixMedRefundProcessor.RefundStatus.REJECTED) {
            channels.add("webhook");
        }
        return List.copyOf(channels);
    }

    private String priorityFor(
            PixMedRefundProcessor.RefundReason reason,
            PixMedRefundProcessor.RefundStatus status,
            BigDecimal amount) {
        if (reason == PixMedRefundProcessor.RefundReason.FRAUD
                || status == PixMedRefundProcessor.RefundStatus.REJECTED
                || amount.compareTo(new BigDecimal("5000.00")) >= 0) {
            return "CRITICAL";
        }
        return "NORMAL";
    }

    private RefundStage stageFor(
            PixMedRefundProcessor.RefundStatus status) {
        return switch (status) {
            case ACCEPTED -> RefundStage.ACCEPTED;
            case PROCESSING -> RefundStage.PROCESSING;
            case REJECTED -> RefundStage.REJECTED;
            case COMPLETED -> RefundStage.COMPLETED;
        };
    }

    private String eventDigest(
            String notificationId,
            String recipientId,
            List<String> channels,
            String priority,
            RefundNotificationPayload payload) {
        List<String> values = List.of(
                SCHEMA_VERSION,
                EVENT_TYPE,
                notificationId,
                recipientId,
                String.join(",", channels),
                priority,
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

    private String requiredText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " deve ser informado.");
        }
        return value.trim();
    }

    private BigDecimal positiveAmount(BigDecimal amount) {
        if (amount == null
                || amount.signum() <= 0
                || amount.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException(
                    "O valor da devolução deve ser positivo e ter no máximo duas casas decimais.");
        }
        return amount.setScale(2, RoundingMode.UNNECESSARY);
    }

    @FunctionalInterface
    public interface NotificationPublisher {
        void publish(RefundNotificationEvent event);
    }

    public enum RefundStage {
        RECEIVED,
        VALIDATED,
        SUBMISSION_STARTED,
        ACCEPTED,
        PROCESSING,
        REJECTED,
        COMPLETED,
        EVENT_READY,
        EVENT_PUBLISHED
    }

    public record RefundTransition(
            RefundStage from,
            RefundStage to,
            String reason,
            Instant occurredAt) {

        public RefundTransition {
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
            Objects.requireNonNull(reason, "reason");
            Objects.requireNonNull(occurredAt, "occurredAt");
        }

        public Map<String, Object> asMap() {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("from", from.name());
            value.put("to", to.name());
            value.put("reason", reason);
            value.put("occurredAt", occurredAt.toString());
            return Collections.unmodifiableMap(value);
        }
    }

    public record RefundNotificationPayload(
            String event,
            String transactionId,
            String refundId,
            BigDecimal amount,
            PixMedRefundProcessor.RefundStatus status,
            PixMedRefundProcessor.RefundReason reason,
            String protocol,
            Instant processedAt) {

        public RefundNotificationPayload {
            Objects.requireNonNull(event, "event");
            Objects.requireNonNull(transactionId, "transactionId");
            Objects.requireNonNull(refundId, "refundId");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(reason, "reason");
            Objects.requireNonNull(processedAt, "processedAt");
        }

        public Map<String, Object> asMap() {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("event", event);
            value.put("transactionId", transactionId);
            value.put("refundId", refundId);
            value.put("amount", amount.toPlainString());
            value.put("status", status.name());
            value.put("reason", reason.name());
            value.put("protocol", protocol);
            value.put("processedAt", processedAt.toString());
            return Collections.unmodifiableMap(value);
        }
    }

    public record RefundNotificationEvent(
            String schemaVersion,
            String eventType,
            String notificationId,
            String recipientId,
            List<String> channels,
            String priority,
            int statusSequence,
            String sourceDigest,
            RefundNotificationPayload payload) {

        public RefundNotificationEvent {
            Objects.requireNonNull(schemaVersion, "schemaVersion");
            Objects.requireNonNull(eventType, "eventType");
            Objects.requireNonNull(notificationId, "notificationId");
            Objects.requireNonNull(recipientId, "recipientId");
            channels = List.copyOf(channels);
            Objects.requireNonNull(priority, "priority");
            Objects.requireNonNull(payload, "payload");
            if (statusSequence
                    != PixMedRefundNotificationOrchestrator.statusSequence(payload.status())) {
                throw new IllegalArgumentException("A sequência não corresponde ao status MED.");
            }
            Objects.requireNonNull(sourceDigest, "sourceDigest");
        }

        public RefundNotificationEvent(
                String schemaVersion,
                String eventType,
                String notificationId,
                String recipientId,
                List<String> channels,
                String priority,
                String sourceDigest,
                RefundNotificationPayload payload) {
            this(
                    schemaVersion,
                    eventType,
                    notificationId,
                    recipientId,
                    channels,
                    priority,
                    PixMedRefundNotificationOrchestrator.statusSequence(payload.status()),
                    sourceDigest,
                    payload);
        }

        public Map<String, Object> asMap() {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("schemaVersion", schemaVersion);
            value.put("eventType", eventType);
            value.put("notificationId", notificationId);
            value.put("recipientId", recipientId);
            value.put("channels", channels);
            value.put("priority", priority);
            value.put("statusSequence", statusSequence);
            value.put("sourceDigest", sourceDigest);
            value.put("payload", payload.asMap());
            return Collections.unmodifiableMap(value);
        }
    }

    public record RefundCaseResult(
            String refundId,
            String originalEndToEndId,
            BigDecimal amount,
            PixMedRefundProcessor.RefundReason reason,
            PixMedRefundProcessor.RefundStatus status,
            String protocol,
            String recipientId,
            RefundNotificationEvent event,
            List<RefundTransition> transitions,
            boolean notificationPublished) {

        public RefundCaseResult {
            Objects.requireNonNull(refundId, "refundId");
            Objects.requireNonNull(originalEndToEndId, "originalEndToEndId");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(reason, "reason");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(recipientId, "recipientId");
            Objects.requireNonNull(event, "event");
            transitions = List.copyOf(transitions);
            if (transitions.isEmpty()) {
                throw new IllegalArgumentException(
                        "A devolução deve registrar ao menos uma transição.");
            }
        }

        public RefundStage finalStage() {
            return transitions.get(transitions.size() - 1).to();
        }

        public Map<String, Object> asMap() {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("refundId", refundId);
            value.put("originalEndToEndId", originalEndToEndId);
            value.put("amount", amount.toPlainString());
            value.put("reason", reason.name());
            value.put("status", status.name());
            value.put("protocol", protocol);
            value.put("recipientId", recipientId);
            value.put("event", event.asMap());
            value.put(
                    "transitions",
                    transitions.stream().map(RefundTransition::asMap).toList());
            value.put("notificationPublished", notificationPublished);
            return Collections.unmodifiableMap(value);
        }
    }

    public record RefundBatchSummary(
            int totalCount,
            BigDecimal totalAmount,
            Map<String, Integer> statusCounts,
            Map<String, Integer> reasonCounts,
            int notificationPublishedCount,
            int criticalPriorityCount) {

        public RefundBatchSummary {
            Objects.requireNonNull(totalAmount, "totalAmount");
            statusCounts = Collections.unmodifiableMap(
                    new TreeMap<>(statusCounts));
            reasonCounts = Collections.unmodifiableMap(
                    new TreeMap<>(reasonCounts));
        }

        public Map<String, Object> asMap() {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("totalCount", totalCount);
            value.put("totalAmount", totalAmount.toPlainString());
            value.put("statusCounts", statusCounts);
            value.put("reasonCounts", reasonCounts);
            value.put("notificationPublishedCount", notificationPublishedCount);
            value.put("criticalPriorityCount", criticalPriorityCount);
            return Collections.unmodifiableMap(value);
        }
    }

    private static final class RefundTrace {

        private static final Map<RefundStage, List<RefundStage>> ALLOWED =
                allowedTransitions();

        private final Clock clock;
        private final List<RefundTransition> transitions = new ArrayList<>();
        private RefundStage current = RefundStage.RECEIVED;

        private RefundTrace(Clock clock) {
            this.clock = clock;
        }

        private void move(RefundStage next, String reason) {
            Objects.requireNonNull(next, "next");
            if (reason == null || reason.isBlank()) {
                throw new IllegalArgumentException(
                        "O motivo da transição deve ser informado.");
            }
            List<RefundStage> allowed = ALLOWED.get(current);
            if (allowed == null || !allowed.contains(next)) {
                throw new IllegalStateException(
                        "Transição MED não permitida: " + current + " -> " + next);
            }
            transitions.add(new RefundTransition(
                    current,
                    next,
                    reason,
                    Instant.now(clock)));
            current = next;
        }

        private List<RefundTransition> transitions() {
            return List.copyOf(transitions);
        }

        private static Map<RefundStage, List<RefundStage>> allowedTransitions() {
            EnumMap<RefundStage, List<RefundStage>> values =
                    new EnumMap<>(RefundStage.class);
            values.put(
                    RefundStage.RECEIVED,
                    List.of(RefundStage.VALIDATED));
            values.put(
                    RefundStage.VALIDATED,
                    List.of(RefundStage.SUBMISSION_STARTED));
            values.put(
                    RefundStage.SUBMISSION_STARTED,
                    List.of(
                            RefundStage.ACCEPTED,
                            RefundStage.PROCESSING,
                            RefundStage.REJECTED,
                            RefundStage.COMPLETED));
            values.put(
                    RefundStage.ACCEPTED,
                    List.of(RefundStage.EVENT_READY));
            values.put(
                    RefundStage.PROCESSING,
                    List.of(RefundStage.EVENT_READY));
            values.put(
                    RefundStage.REJECTED,
                    List.of(RefundStage.EVENT_READY));
            values.put(
                    RefundStage.COMPLETED,
                    List.of(RefundStage.EVENT_READY));
            values.put(
                    RefundStage.EVENT_READY,
                    List.of(RefundStage.EVENT_PUBLISHED));
            return Collections.unmodifiableMap(values);
        }
    }
}

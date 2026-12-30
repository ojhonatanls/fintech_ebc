// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import br.com.ebc.core.transacao.Transacao;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.regex.Pattern;

@Service
public class LedgerSettlementEventPublisher {

    public static final String SCHEMA_VERSION = "1.0";
    public static final String TRANSACTION_EVENT_TYPE = "LEDGER_SETTLEMENT_V1";
    public static final String BATCH_EVENT_TYPE = "LEDGER_SETTLEMENT_BATCH_V1";
    public static final String RECONCILIATION_EVENT_TYPE =
            "LEDGER_SETTLEMENT_RECONCILIATION_V1";

    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final Pattern BATCH_ID_PATTERN =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,63}");
    private static final Pattern TRANSACTION_ID_PATTERN =
            Pattern.compile("[1-9][0-9]{0,18}");
    private static final Pattern RISK_ASSESSMENT_DIGEST_PATTERN =
            Pattern.compile("[0-9a-f]{64}");
    private static final int MAXIMUM_BATCH_SIZE = 50_000;

    private final OutboxEventService outboxEventService;
    private final ObjectMapper objectMapper;

    public LedgerSettlementEventPublisher(
            OutboxEventService outboxEventService,
            ObjectMapper objectMapper) {
        this.outboxEventService = Objects.requireNonNull(
                outboxEventService,
                "O serviço de outbox deve ser informado.");
        this.objectMapper = Objects.requireNonNull(
                objectMapper,
                "O serializador JSON deve ser informado.");
    }

    @Transactional
    public OutboxEvent publish(Transacao transacao) {
        return publish(
                transacao,
                railForTransactionType(transacao == null ? null : transacao.getTipo()));
    }

    @Transactional
    public OutboxEvent publish(Transacao transacao, String rail) {
        SettlementEntry entry = entryFrom(transacao, rail);
        Map<String, Object> payload = transactionEvent(entry);
        return outboxEventService.enfileirar(
                TRANSACTION_EVENT_TYPE,
                Long.valueOf(entry.transactionId()),
                serialize(payload));
    }

    @Transactional
    public OutboxEvent publishBatch(
            String batchId,
            LocalDate referenceDate,
            Collection<SettlementEntry> settlements) {
        SettlementBatch batch = prepareBatch(batchId, referenceDate, settlements);
        return publishBatch(batch);
    }

    OutboxEvent publishBatch(SettlementBatch batch) {
        Objects.requireNonNull(batch, "O lote de liquidação deve ser informado.");
        return outboxEventService.enfileirar(
                BATCH_EVENT_TYPE,
                batch.aggregateId(),
                serialize(batch.asMap()));
    }

    public SettlementBatch prepareBatch(
            String batchId,
            LocalDate referenceDate,
            Collection<SettlementEntry> settlements) {
        String normalizedBatchId = normalizeBatchId(batchId);
        Objects.requireNonNull(referenceDate, "referenceDate");
        List<SettlementEntry> normalizedEntries = normalizeEntries(
                referenceDate, settlements);
        if (normalizedEntries.isEmpty()) {
            throw new IllegalArgumentException(
                    "O lote precisa conter ao menos uma liquidação.");
        }

        List<SettlementEntry> orderedEntries = normalizedEntries.stream()
                .sorted(Comparator.comparingLong(
                        entry -> Long.parseLong(entry.transactionId())))
                .toList();
        Map<String, RailAccumulator> totals = aggregate(orderedEntries);
        List<RailSummary> railSummaries = summaries(totals);
        BigDecimal settledVolume = railSummaries.stream()
                .map(RailSummary::settledVolume)
                .reduce(ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.UNNECESSARY);
        String sourceDigest = batchDigest(orderedEntries);
        Long aggregateId = Long.valueOf(orderedEntries.get(0).transactionId());
        return new SettlementBatch(
                normalizedBatchId,
                referenceDate,
                orderedEntries,
                railSummaries,
                orderedEntries.size(),
                settledVolume,
                sourceDigest,
                aggregateId);
    }

    private Map<String, Object> transactionEvent(SettlementEntry entry) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("schemaVersion", SCHEMA_VERSION);
        payload.put("eventType", TRANSACTION_EVENT_TYPE);
        payload.put("transaction_id", entry.transactionId());
        payload.put("rail", entry.rail());
        payload.put("amount", entry.amount().toPlainString());
        payload.put("settled_at", entry.settledAt().toString());
        payload.put("reference_date", entry.settledAt().toLocalDate().toString());
        if (entry.riskAssessmentDigest() != null) {
            payload.put("risk_assessment_digest", entry.riskAssessmentDigest());
        }
        payload.put("sourceDigest", entryDigest(entry));
        return Collections.unmodifiableMap(payload);
    }

    private SettlementEntry entryFrom(Transacao transacao, String rail) {
        if (transacao == null) {
            throw new IllegalArgumentException("A transação deve ser informada.");
        }
        if (transacao.getId() == null || transacao.getId() <= 0) {
            throw new IllegalArgumentException(
                    "A transação precisa estar persistida antes da liquidação.");
        }
        if (!"CONCLUIDA".equals(transacao.getStatus())) {
            throw new IllegalArgumentException(
                    "Somente transações concluídas podem ser liquidadas.");
        }
        if (transacao.getCriadoEm() == null) {
            throw new IllegalArgumentException(
                    "A data de criação da transação deve ser informada.");
        }
        return normalizeEntry(new SettlementEntry(
                Long.toString(transacao.getId()),
                rail,
                transacao.getValor(),
                transacao.getCriadoEm(),
                transacao.getRiskAssessmentDigest()));
    }

    private List<SettlementEntry> normalizeEntries(
            LocalDate referenceDate,
            Collection<SettlementEntry> settlements) {
        Objects.requireNonNull(settlements, "settlements");
        if (settlements.size() > MAXIMUM_BATCH_SIZE) {
            throw new IllegalArgumentException(
                    "O lote excede o limite de liquidações permitido.");
        }
        List<SettlementEntry> normalized = new ArrayList<>(settlements.size());
        Map<String, Boolean> seen = new LinkedHashMap<>();
        for (SettlementEntry entry : settlements) {
            SettlementEntry normalizedEntry = normalizeEntry(entry);
            if (!referenceDate.equals(
                    normalizedEntry.settledAt().toLocalDate())) {
                throw new IllegalArgumentException(
                        "A liquidação não pertence à data de referência do lote.");
            }
            if (seen.put(normalizedEntry.transactionId(), Boolean.TRUE) != null) {
                throw new IllegalArgumentException(
                        "O lote contém identificadores de transação duplicados.");
            }
            normalized.add(normalizedEntry);
        }
        return List.copyOf(normalized);
    }

    private SettlementEntry normalizeEntry(SettlementEntry entry) {
        Objects.requireNonNull(entry, "settlement");
        String transactionId = normalizeTransactionId(entry.transactionId());
        String rail = normalizeRail(entry.rail());
        BigDecimal amount = normalizeAmount(entry.amount());
        LocalDateTime settledAt = Objects.requireNonNull(
                entry.settledAt(),
                "settledAt");
        String riskAssessmentDigest = entry.riskAssessmentDigest();
        if (riskAssessmentDigest != null
                && (!"CARD".equals(rail)
                || !RISK_ASSESSMENT_DIGEST_PATTERN.matcher(
                        riskAssessmentDigest).matches())) {
            throw new IllegalArgumentException(
                    "O digest de risco exige modalidade CARD e formato SHA-256.");
        }
        return new SettlementEntry(
                transactionId,
                rail,
                amount,
                settledAt,
                riskAssessmentDigest);
    }

    private String normalizeBatchId(String batchId) {
        if (batchId == null || !BATCH_ID_PATTERN.matcher(batchId).matches()) {
            throw new IllegalArgumentException(
                    "O identificador do lote possui formato inválido.");
        }
        return batchId;
    }

    private String normalizeTransactionId(String transactionId) {
        if (transactionId == null
                || !TRANSACTION_ID_PATTERN.matcher(transactionId).matches()) {
            throw new IllegalArgumentException(
                    "O identificador da transação deve ser numérico e positivo.");
        }
        try {
            Long.parseLong(transactionId);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(
                    "O identificador da transação excede o limite permitido.",
                    exception);
        }
        return transactionId;
    }

    private String normalizeRail(String rail) {
        if (rail == null || rail.isBlank()) {
            throw new IllegalArgumentException(
                    "A modalidade de liquidação deve ser informada.");
        }
        String normalized = rail.trim().toUpperCase();
        if (!("PIX".equals(normalized)
                || "TED".equals(normalized)
                || "BOLETO".equals(normalized)
                || "CARD".equals(normalized))) {
            throw new IllegalArgumentException(
                    "A modalidade de liquidação não é suportada.");
        }
        return normalized;
    }

    private BigDecimal normalizeAmount(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException(
                    "O valor liquidado deve ser positivo.");
        }
        try {
            return amount.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException(
                    "O valor liquidado deve ter no máximo duas casas decimais.",
                    exception);
        }
    }

    private String railForTransactionType(String transactionType) {
        if ("PIX".equals(transactionType)) {
            return "PIX";
        }
        if ("TRANSFERENCIA".equals(transactionType)) {
            return "TED";
        }
        if ("COMPRA_CARTAO_CREDITO".equals(transactionType)
                || "COMPRA_CARTAO_DEBITO".equals(transactionType)) {
            return "CARD";
        }
        throw new IllegalArgumentException(
                "O tipo da transação não possui modalidade de liquidação.");
    }

    private Map<String, RailAccumulator> aggregate(
            List<SettlementEntry> entries) {
        Map<String, RailAccumulator> totals = new TreeMap<>();
        for (SettlementEntry entry : entries) {
            totals.computeIfAbsent(entry.rail(), ignored -> new RailAccumulator())
                    .add(entry.amount());
        }
        return totals;
    }

    private List<RailSummary> summaries(
            Map<String, RailAccumulator> totals) {
        List<RailSummary> summaries = new ArrayList<>(totals.size());
        totals.forEach((rail, accumulator) -> summaries.add(
                new RailSummary(
                        rail,
                        accumulator.transactionCount(),
                        accumulator.settledVolume())));
        return List.copyOf(summaries);
    }

    private String entryDigest(SettlementEntry entry) {
        return sha256(canonicalEntry(entry));
    }

    private String batchDigest(List<SettlementEntry> entries) {
        StringBuilder canonical = new StringBuilder();
        for (int index = 0; index < entries.size(); index++) {
            if (index > 0) {
                canonical.append('\n');
            }
            canonical.append(canonicalEntry(entries.get(index)));
        }
        return sha256(canonical.toString());
    }

    private String canonicalEntry(SettlementEntry entry) {
        String canonical = entry.transactionId()
                + "|" + entry.rail()
                + "|" + entry.amount().toPlainString()
                + "|" + entry.settledAt();
        return entry.riskAssessmentDigest() == null
                ? canonical
                : canonical + "|risk:" + entry.riskAssessmentDigest();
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

    private String serialize(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException(
                    "Não foi possível serializar o evento de liquidação.",
                    exception);
        }
    }

    private static final class RailAccumulator {

        private int transactionCount;
        private BigDecimal settledVolume = ZERO;

        private void add(BigDecimal amount) {
            transactionCount++;
            settledVolume = settledVolume.add(amount).setScale(
                    2, RoundingMode.UNNECESSARY);
        }

        private int transactionCount() {
            return transactionCount;
        }

        private BigDecimal settledVolume() {
            return settledVolume;
        }
    }

    public record SettlementEntry(
            String transactionId,
            String rail,
            BigDecimal amount,
            LocalDateTime settledAt,
            String riskAssessmentDigest) {

        public SettlementEntry(
                String transactionId,
                String rail,
                BigDecimal amount,
                LocalDateTime settledAt) {
            this(transactionId, rail, amount, settledAt, null);
        }

        public static SettlementEntry fromTransaction(
                Transacao transacao,
                String rail) {
            if (transacao == null || transacao.getId() == null) {
                throw new IllegalArgumentException(
                        "A transação precisa estar persistida.");
            }
            return new SettlementEntry(
                    Long.toString(transacao.getId()),
                    rail,
                    transacao.getValor(),
                    transacao.getCriadoEm(),
                    transacao.getRiskAssessmentDigest());
        }

        public Map<String, Object> asMap() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("transaction_id", transactionId);
            result.put("rail", rail);
            result.put("amount", amount == null ? null : amount.toPlainString());
            result.put("settled_at", settledAt == null ? null : settledAt.toString());
            if (riskAssessmentDigest != null) {
                result.put("risk_assessment_digest", riskAssessmentDigest);
            }
            return Collections.unmodifiableMap(result);
        }
    }

    public record RailSummary(
            String rail,
            int transactionCount,
            BigDecimal settledVolume) {

        public Map<String, Object> asMap() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("rail", rail);
            result.put("transactionCount", transactionCount);
            result.put("settledVolume", settledVolume.toPlainString());
            return Collections.unmodifiableMap(result);
        }
    }

    public record SettlementBatch(
            String batchId,
            LocalDate referenceDate,
            List<SettlementEntry> transactions,
            List<RailSummary> rails,
            int transactionCount,
            BigDecimal settledVolume,
            String sourceDigest,
            Long aggregateId) {

        public SettlementBatch {
            Objects.requireNonNull(batchId, "batchId");
            Objects.requireNonNull(referenceDate, "referenceDate");
            transactions = List.copyOf(transactions);
            rails = List.copyOf(rails);
            Objects.requireNonNull(settledVolume, "settledVolume");
            Objects.requireNonNull(sourceDigest, "sourceDigest");
            Objects.requireNonNull(aggregateId, "aggregateId");
        }

        public Map<String, Object> asMap() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("schemaVersion", SCHEMA_VERSION);
            result.put("eventType", BATCH_EVENT_TYPE);
            result.put("batch_id", batchId);
            result.put("reference_date", referenceDate.toString());
            result.put("transactionCount", transactionCount);
            result.put("settledVolume", settledVolume.toPlainString());
            result.put("sourceDigest", sourceDigest);
            result.put(
                    "rails",
                    rails.stream().map(RailSummary::asMap).toList());
            result.put(
                    "transactions",
                    transactions.stream().map(SettlementEntry::asMap).toList());
            return Collections.unmodifiableMap(result);
        }
    }
}

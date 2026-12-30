// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import br.com.ebc.core.common.exception.BusinessException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

@Service
public class LedgerSettlementReconciliationService {

    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final Pattern BATCH_ID_PATTERN =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,63}");
    private static final Pattern DIGEST_PATTERN = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern RISK_ASSESSMENT_DIGEST_PATTERN =
            Pattern.compile("[0-9a-f]{64}");
    private static final Pattern SIGNATURE_PATTERN = Pattern.compile("[0-9a-f]{64}");
    private static final int MAXIMUM_STATEMENT_SIZE = 50_000;

    private final LedgerSettlementBatchRepository batchRepository;
    private final LedgerSettlementBatchItemRepository itemRepository;
    private final LedgerSettlementReconciliationRepository reconciliationRepository;
    private final LedgerSettlementReconciliationLineRepository lineRepository;
    private final OutboxEventService outboxEventService;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final String bankHmacSecret;

    public LedgerSettlementReconciliationService(
            LedgerSettlementBatchRepository batchRepository,
            LedgerSettlementBatchItemRepository itemRepository,
            LedgerSettlementReconciliationRepository reconciliationRepository,
            LedgerSettlementReconciliationLineRepository lineRepository,
            OutboxEventService outboxEventService,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            @Value("${settlement.bank-hmac-secret:}") String bankHmacSecret) {
        this.batchRepository = Objects.requireNonNull(batchRepository);
        this.itemRepository = Objects.requireNonNull(itemRepository);
        this.reconciliationRepository = Objects.requireNonNull(reconciliationRepository);
        this.lineRepository = Objects.requireNonNull(lineRepository);
        this.outboxEventService = Objects.requireNonNull(outboxEventService);
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.bankHmacSecret = Objects.requireNonNull(bankHmacSecret);
    }

    @Transactional
    public SettlementReconciliationResponse reconcile(
            String batchId,
            SettlementReconciliationRequest request,
            String signature) {
        validarBatchId(batchId);
        List<NormalizedObservation> observations = normalize(request);
        String inputDigest = inputDigest(observations);
        verifySignature(
                "POST\n" + batchId + "\n" + request.submissionId() + "\n" + inputDigest,
                signature);
        LedgerSettlementBatch batch = batchRepository.findByBatchIdForUpdate(batchId)
                .orElseThrow(() -> new BusinessException("Lote de liquidacao nao encontrado"));
        if (!LedgerSettlementBatch.PUBLICADO.equals(batch.getStatus())) {
            throw new BusinessException(
                    "Somente lotes publicados podem receber conciliacao bancaria");
        }

        Optional<LedgerSettlementReconciliation> existing =
                reconciliationRepository.findByBatchIdAndSubmissionId(
                        batch.getId(), request.submissionId());
        if (existing.isPresent()) {
            LedgerSettlementReconciliation prior = existing.get();
            if (!prior.getInputDigest().equals(inputDigest)) {
                throw new BusinessException(
                        "Identificador de submissao ja utilizado com outro extrato");
            }
            if (!Objects.equals(prior.getSourceDigest(), batch.getSourceDigest())) {
                throw new IllegalStateException(
                        "Submissao persistida aponta para outro fingerprint do lote.");
            }
            return response(
                    batch,
                    prior,
                    lineRepository.findByReconciliationIdOrderByTransacaoIdAsc(
                            prior.getReconciliationId()));
        }

        List<LedgerSettlementBatchItem> expectedItems =
                itemRepository.findByBatchIdOrderByTransacaoIdAsc(batch.getId());
        validateBatchIntegrity(batch, expectedItems);
        ReconciliationCalculation calculation =
                calculate(expectedItems, observations);

        UUID reconciliationId = UUID.randomUUID();
        SettlementReconciliationResponse report = response(
                batch,
                reconciliationId,
                request.submissionId(),
                inputDigest,
                calculation);
        calculation.persistedLines().forEach(
                line -> line.setReconciliationId(reconciliationId));
        OutboxEvent event = outboxEventService.enfileirar(
                LedgerSettlementEventPublisher.RECONCILIATION_EVENT_TYPE,
                batch.getId(),
                serialize(report));
        if (event == null || event.getId() == null) {
            throw new IllegalStateException(
                    "O evento de conciliacao nao foi persistido na outbox.");
        }

        LedgerSettlementReconciliation reconciliation = new LedgerSettlementReconciliation();
        reconciliation.setReconciliationId(reconciliationId);
        reconciliation.setBatchId(batch.getId());
        reconciliation.setSubmissionId(request.submissionId());
        reconciliation.setInputDigest(inputDigest);
        reconciliation.setSourceDigest(batch.getSourceDigest());
        reconciliation.setOutboxEventId(event.getId());
        reconciliation.setExpectedCount(calculation.expectedCount());
        reconciliation.setObservedCount(calculation.observedCount());
        reconciliation.setMatchedCount(calculation.matchedCount());
        reconciliation.setExpectedVolume(calculation.expectedVolume());
        reconciliation.setObservedVolume(calculation.observedVolume());
        reconciliation.setMatchedVolume(calculation.matchedVolume());
        reconciliation.setNetVariance(calculation.netVariance());
        reconciliation.setStatus(report.status());
        reconciliation.setCreatedAt(LocalDateTime.now());
        reconciliationRepository.save(reconciliation);

        lineRepository.saveAll(calculation.persistedLines());
        itemRepository.saveAll(calculation.updatedItems());
        return report;
    }

    @Transactional(readOnly = true)
    public SettlementReconciliationResponse get(
            String batchId,
            UUID reconciliationId,
            String signature) {
        validarBatchId(batchId);
        if (reconciliationId == null) {
            throw new BusinessException("Identificador de conciliacao obrigatorio");
        }
        verifySignature(
                "GET\n" + batchId + "\n" + reconciliationId,
                signature);
        LedgerSettlementBatch batch = batchRepository.findByBatchId(batchId)
                .orElseThrow(() -> new BusinessException("Lote de liquidacao nao encontrado"));
        LedgerSettlementReconciliation reconciliation =
                reconciliationRepository.findByReconciliationIdAndBatchId(
                        reconciliationId, batch.getId())
                        .orElseThrow(() -> new BusinessException(
                                "Conciliacao do lote nao encontrada"));
        List<LedgerSettlementReconciliationLine> lines =
                lineRepository.findByReconciliationIdOrderByTransacaoIdAsc(
                        reconciliationId);
        return response(batch, reconciliation, lines);
    }

    @Transactional(readOnly = true)
    public SettlementReconciliationResponse getBySubmissionId(
            String batchId,
            UUID submissionId,
            String signature) {
        validarBatchId(batchId);
        if (submissionId == null) {
            throw new BusinessException("Identificador de submissao obrigatorio");
        }
        verifySignature(
                "GET\n" + batchId + "\n" + submissionId,
                signature);
        LedgerSettlementBatch batch = batchRepository.findByBatchId(batchId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Lote de liquidacao nao encontrado"));
        LedgerSettlementReconciliation reconciliation =
                reconciliationRepository.findByBatchIdAndSubmissionId(
                        batch.getId(), submissionId)
                        .orElseThrow(() -> new ResponseStatusException(
                                HttpStatus.NOT_FOUND,
                                "Submissao de conciliacao do lote nao encontrada"));
        List<LedgerSettlementReconciliationLine> lines =
                lineRepository.findByReconciliationIdOrderByTransacaoIdAsc(
                        reconciliation.getReconciliationId());
        return response(batch, reconciliation, lines);
    }

    @Transactional
    public PixMedRefundReconciliationRequest.Response reconcilePixMedRefunds(
            PixMedRefundReconciliationRequest request,
            String signature) {
        if (request == null
                || request.submissionId() == null
                || request.referenceDate() == null
                || request.observedCount() < 0
                || (request.expectedCount() != null && request.expectedCount() < 0)) {
            throw new BusinessException("Campos da conciliacao PIX MED invalidos");
        }
        if (request.sourceDigest() == null
                || !DIGEST_PATTERN.matcher(request.sourceDigest()).matches()) {
            throw new BusinessException("Digest BACEN da conciliacao PIX MED invalido");
        }
        BigDecimal expectedVolume = reconciliationMoney(request.expectedVolume());
        BigDecimal observedVolume = reconciliationMoney(request.observedVolume());
        validatePixMedEvidenceReference(request);
        String canonical = String.join("\n",
                request.referenceDate().toString(),
                request.submissionId().toString(),
                request.expectedCount() == null ? "" : request.expectedCount().toString(),
                Integer.toString(request.observedCount()),
                expectedVolume.toPlainString(),
                observedVolume.toPlainString(),
                request.sourceDigest());
        if (request.evidenceObjectKey() != null) {
            canonical += "\n" + request.evidenceObjectKey()
                    + "\n" + request.evidenceObjectSha256();
        }
        String inputDigest = sha256(canonical);
        if (!inputDigest.equals(request.inputDigest())) {
            throw new BusinessException("Digest de entrada da conciliacao PIX MED invalido");
        }
        verifySignature(
                "POST\n" + request.referenceDate() + "\n"
                        + request.submissionId() + "\n" + inputDigest,
                signature);

        List<PixMedRefundReconciliationRequest.Response> prior =
                jdbcTemplate.query("""
                        SELECT reconciliation_id, submission_id, reference_date,
                               expected_count, observed_count, expected_volume,
                               observed_volume, net_variance, source_digest,
                               input_digest, status, evidence_object_key,
                               evidence_object_sha256
                          FROM pix_med_refund_reconciliation
                         WHERE reference_date = ? AND submission_id = ?
                        """,
                        this::pixMedRefundResponse,
                        request.referenceDate(),
                        request.submissionId());
        if (!prior.isEmpty()) {
            PixMedRefundReconciliationRequest.Response existing = prior.get(0);
            if (!existing.inputDigest().equals(inputDigest)) {
                throw new BusinessException(
                        "Submissao PIX MED reutilizada com outro resultado");
            }
            return existing;
        }

        BigDecimal variance = expectedVolume.subtract(observedVolume)
                .setScale(2, RoundingMode.UNNECESSARY);
        boolean countMatches = request.expectedCount() == null
                || request.expectedCount() == request.observedCount();
        boolean reconciled = countMatches && variance.signum() == 0;
        String status = reconciled ? "RECONCILED" : "DIVERGENT";
        UUID reconciliationId = UUID.randomUUID();
        PixMedRefundReconciliationRequest.Response response =
                new PixMedRefundReconciliationRequest.Response(
                        reconciliationId,
                        request.submissionId(),
                        request.referenceDate(),
                        request.expectedCount(),
                        request.observedCount(),
                        expectedVolume,
                        observedVolume,
                        variance,
                        request.sourceDigest(),
                        inputDigest,
                        status,
                        reconciled,
                        request.evidenceObjectKey(),
                        request.evidenceObjectSha256());
        OutboxEvent event = outboxEventService.enfileirar(
                "PIX_MED_REFUND_RECONCILIATION_V1",
                Math.max(1L, reconciliationId.getLeastSignificantBits() & Long.MAX_VALUE),
                serializePixMedRefund(response));
        if (event == null || event.getId() == null) {
            throw new IllegalStateException(
                    "Evento de conciliacao PIX MED nao foi persistido na outbox");
        }
        int inserted = jdbcTemplate.update("""
                INSERT INTO pix_med_refund_reconciliation (
                    reconciliation_id, reference_date, submission_id, input_digest,
                    source_digest, expected_count, observed_count, expected_volume,
                    observed_volume, net_variance, status, outbox_event_id,
                    evidence_object_key, evidence_object_sha256, created_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP)
                """,
                reconciliationId,
                request.referenceDate(),
                request.submissionId(),
                inputDigest,
                request.sourceDigest(),
                request.expectedCount(),
                request.observedCount(),
                expectedVolume,
                observedVolume,
                variance,
                status,
                event.getId(),
                request.evidenceObjectKey(),
                request.evidenceObjectSha256());
        if (inserted != 1) {
            throw new IllegalStateException(
                    "Resumo de conciliacao PIX MED nao foi persistido");
        }
        return response;
    }

    private void validatePixMedEvidenceReference(
            PixMedRefundReconciliationRequest request) {
        String objectKey = request.evidenceObjectKey();
        String objectDigest = request.evidenceObjectSha256();
        if (objectKey == null && objectDigest == null) {
            return;
        }
        if (objectKey == null
                || objectDigest == null
                || !DIGEST_PATTERN.matcher(objectDigest).matches()) {
            throw new BusinessException("Referencia de evidencia PIX MED invalida");
        }
        String prefix = "settlements/pix-med/reference_date="
                + request.referenceDate() + "/batch=";
        String suffix = "/" + objectDigest + ".jsonl";
        String batchId = objectKey.startsWith(prefix) && objectKey.endsWith(suffix)
                ? objectKey.substring(prefix.length(), objectKey.length() - suffix.length())
                : "";
        if (!BATCH_ID_PATTERN.matcher(batchId).matches()) {
            throw new BusinessException("Objeto de evidencia PIX MED fora da particao");
        }
    }

    private BigDecimal reconciliationMoney(BigDecimal value) {
        if (value == null || value.signum() < 0
                || value.stripTrailingZeros().scale() > 2
                || value.precision() > 18) {
            throw new BusinessException(
                    "Volume PIX MED deve ser monetario, nao negativo e caber no ledger");
        }
        return value.setScale(2, RoundingMode.UNNECESSARY);
    }

    private PixMedRefundReconciliationRequest.Response pixMedRefundResponse(
            ResultSet result,
            int row) throws SQLException {
        Integer expectedCount = (Integer) result.getObject("expected_count");
        String status = result.getString("status");
        return new PixMedRefundReconciliationRequest.Response(
                result.getObject("reconciliation_id", UUID.class),
                result.getObject("submission_id", UUID.class),
                result.getObject("reference_date", LocalDate.class),
                expectedCount,
                result.getInt("observed_count"),
                result.getBigDecimal("expected_volume"),
                result.getBigDecimal("observed_volume"),
                result.getBigDecimal("net_variance"),
                result.getString("source_digest"),
                result.getString("input_digest"),
                status,
                "RECONCILED".equals(status),
                result.getString("evidence_object_key"),
                result.getString("evidence_object_sha256"));
    }

    private void validarBatchId(String batchId) {
        if (batchId == null || !BATCH_ID_PATTERN.matcher(batchId).matches()) {
            throw new BusinessException("Identificador de lote invalido");
        }
    }

    private List<NormalizedObservation> normalize(
            SettlementReconciliationRequest request) {
        if (request == null || request.submissionId() == null || request.entries() == null) {
            throw new BusinessException(
                    "Identificador de submissao e linhas bancarias sao obrigatorios");
        }
        if (request.entries().size() > MAXIMUM_STATEMENT_SIZE) {
            throw new BusinessException(
                    "O extrato excede o limite de linhas permitido");
        }

        List<NormalizedObservation> normalized = new ArrayList<>(request.entries().size());
        for (int index = 0; index < request.entries().size(); index++) {
            SettlementBankEntry entry = request.entries().get(index);
            if (entry == null || entry.transactionId() == null
                    || entry.transactionId() <= 0
                    || entry.rail() == null
                    || entry.amount() == null) {
                throw new BusinessException(
                        "Linha bancaria invalida na posicao " + (index + 1));
            }
            String rail = entry.rail().trim().toUpperCase(Locale.ROOT);
            if (!"PIX".equals(rail) && !"TED".equals(rail) && !"CARD".equals(rail)) {
                throw new BusinessException(
                        "Modalidade bancaria nao suportada na linha " + (index + 1));
            }
            BigDecimal amount = entry.amount();
            if (amount.signum() < 0 || amount.stripTrailingZeros().scale() > 2) {
                throw new BusinessException(
                        "Valor bancario invalido na linha " + (index + 1));
            }
            try {
                amount = amount.setScale(2, RoundingMode.UNNECESSARY);
            } catch (ArithmeticException exception) {
                throw new BusinessException(
                        "Valor bancario invalido na linha " + (index + 1));
            }
            if (amount.precision() > 18) {
                throw new BusinessException(
                        "Valor bancario excede o limite na linha " + (index + 1));
            }
            normalized.add(new NormalizedObservation(
                    entry.transactionId(), rail, amount));
        }
        BigDecimal observedVolume = normalized.stream()
                .map(NormalizedObservation::amount)
                .reduce(ZERO, BigDecimal::add);
        if (observedVolume.precision() > 18) {
            throw new BusinessException(
                    "Volume bancario excede o limite permitido");
        }
        return List.copyOf(normalized);
    }

    private String inputDigest(List<NormalizedObservation> observations) {
        String canonical = observations.stream()
                .sorted(Comparator.comparingLong(NormalizedObservation::transactionId)
                        .thenComparing(NormalizedObservation::rail)
                        .thenComparing(NormalizedObservation::amount))
                .map(observation -> observation.transactionId()
                        + "|" + observation.rail()
                        + "|" + observation.amount().toPlainString())
                .collect(Collectors.joining("\n"));
        return sha256(canonical);
    }

    private void validateBatchIntegrity(
            LedgerSettlementBatch batch,
            List<LedgerSettlementBatchItem> items) {
        if (batch.getTransactionCount() == null
                || batch.getTransactionCount() != items.size()
                || batch.getSettledVolume() == null
                || batch.getSourceDigest() == null
                || !DIGEST_PATTERN.matcher(batch.getSourceDigest()).matches()) {
            throw new IllegalStateException(
                    "Resumo e itens do lote de liquidacao sao inconsistentes.");
        }
        BigDecimal itemVolume = sum(items.stream()
                .map(LedgerSettlementBatchItem::getAmount)
                .toList());
        if (itemVolume.compareTo(batch.getSettledVolume()) != 0) {
            throw new IllegalStateException(
                    "Volume dos itens diverge do resumo do lote de liquidacao.");
        }
        String canonical = items.stream()
                .sorted(Comparator.comparing(LedgerSettlementBatchItem::getTransacaoId))
                .map(item -> {
                    String row = item.getTransacaoId()
                            + "|" + item.getRail()
                            + "|" + item.getAmount().toPlainString()
                            + "|" + item.getSettledAt();
                    String riskDigest = item.getRiskAssessmentDigest();
                    if (riskDigest != null
                            && (!"CARD".equals(item.getRail())
                            || !RISK_ASSESSMENT_DIGEST_PATTERN.matcher(
                                    riskDigest).matches())) {
                        throw new IllegalStateException(
                                "Digest de risco invalido nos itens do lote.");
                    }
                    return riskDigest == null ? row : row + "|risk:" + riskDigest;
                })
                .collect(Collectors.joining("\n"));
        if (!sha256(canonical).equals(batch.getSourceDigest())) {
            throw new IllegalStateException(
                    "Fingerprint dos itens nao corresponde ao lote persistido.");
        }
    }

    private ReconciliationCalculation calculate(
            List<LedgerSettlementBatchItem> expectedItems,
            List<NormalizedObservation> observations) {
        Map<Long, LedgerSettlementBatchItem> expectedById = new TreeMap<>();
        for (LedgerSettlementBatchItem item : expectedItems) {
            expectedById.put(item.getTransacaoId(), item);
        }
        Map<Long, List<NormalizedObservation>> observedById = new HashMap<>();
        for (NormalizedObservation observation : observations) {
            observedById.computeIfAbsent(
                    observation.transactionId(), ignored -> new ArrayList<>())
                    .add(observation);
        }

        TreeSet<Long> transactionIds = new TreeSet<>(expectedById.keySet());
        transactionIds.addAll(observedById.keySet());
        List<LedgerSettlementReconciliationLine> persistedLines =
                new ArrayList<>(transactionIds.size());
        List<SettlementReconciliationLineResult> results =
                new ArrayList<>(transactionIds.size());
        List<LedgerSettlementBatchItem> updatedItems = new ArrayList<>(expectedItems.size());
        BigDecimal expectedVolume = sum(expectedItems.stream()
                .map(LedgerSettlementBatchItem::getAmount)
                .toList());
        BigDecimal observedVolume = sum(observations.stream()
                .map(NormalizedObservation::amount)
                .toList());
        BigDecimal matchedVolume = ZERO;
        int matchedCount = 0;

        for (Long transactionId : transactionIds) {
            LedgerSettlementBatchItem expected = expectedById.get(transactionId);
            List<NormalizedObservation> observed = observedById.getOrDefault(
                    transactionId, List.of());
            BigDecimal expectedAmount = expected == null ? null : expected.getAmount();
            BigDecimal observedAmount = observed.isEmpty() ? null : sum(observed.stream()
                    .map(NormalizedObservation::amount)
                    .toList());
            String expectedRail = expected == null ? null : expected.getRail();
            String observedRail = observedRail(observed);
            String outcome = outcome(expected, observed, observedAmount, observedRail);
            BigDecimal variance = zeroIfNull(expectedAmount)
                    .subtract(zeroIfNull(observedAmount))
                    .setScale(2, RoundingMode.UNNECESSARY);

            if (LedgerSettlementReconciliationLine.MATCHED.equals(outcome)) {
                matchedCount++;
                matchedVolume = matchedVolume.add(expectedAmount);
                expected.setStatus(LedgerSettlementBatchItem.CONFERIDO);
            } else if (expected != null) {
                expected.setStatus(LedgerSettlementBatchItem.INCLUSO);
            }
            if (expected != null) {
                updatedItems.add(expected);
            }

            LedgerSettlementReconciliationLine line =
                    new LedgerSettlementReconciliationLine();
            line.setTransacaoId(transactionId);
            line.setExpectedRail(expectedRail);
            line.setObservedRail(observedRail);
            String riskDigest = expected == null
                    ? null
                    : expected.getRiskAssessmentDigest();
            line.setRiskAssessmentDigest(riskDigest);
            line.setExpectedAmount(expectedAmount);
            line.setObservedAmount(observedAmount);
            line.setObservedCount(observed.size());
            line.setVariance(variance);
            line.setOutcome(outcome);
            persistedLines.add(line);
            results.add(new SettlementReconciliationLineResult(
                    transactionId,
                    outcome,
                    expectedRail,
                    observedRail,
                    expectedAmount,
                    observedAmount,
                    observed.size(),
                    variance,
                    riskDigest));
        }

        BigDecimal netVariance = expectedVolume.subtract(observedVolume)
                .setScale(2, RoundingMode.UNNECESSARY);
        boolean reconciled = matchedCount == expectedItems.size()
                && matchedCount == observations.size()
                && netVariance.signum() == 0
                && results.stream().allMatch(line ->
                        LedgerSettlementReconciliationLine.MATCHED.equals(line.outcome()));
        return new ReconciliationCalculation(
                expectedItems.size(),
                observations.size(),
                matchedCount,
                expectedVolume,
                observedVolume,
                matchedVolume.setScale(2, RoundingMode.UNNECESSARY),
                netVariance,
                reconciled,
                List.copyOf(persistedLines),
                List.copyOf(updatedItems),
                List.copyOf(results));
    }

    private String outcome(
            LedgerSettlementBatchItem expected,
            List<NormalizedObservation> observed,
            BigDecimal observedAmount,
            String observedRail) {
        if (observed.size() > 1) {
            return LedgerSettlementReconciliationLine.DUPLICATE_REFERENCE;
        }
        if (expected == null) {
            return LedgerSettlementReconciliationLine.MISSING_INTERNAL;
        }
        if (observed.isEmpty()) {
            return LedgerSettlementReconciliationLine.MISSING_BANK;
        }
        if (!expected.getRail().equals(observedRail)) {
            return LedgerSettlementReconciliationLine.RAIL_MISMATCH;
        }
        if (expected.getAmount().compareTo(observedAmount) != 0) {
            return LedgerSettlementReconciliationLine.AMOUNT_MISMATCH;
        }
        return LedgerSettlementReconciliationLine.MATCHED;
    }

    private String observedRail(List<NormalizedObservation> observations) {
        if (observations.isEmpty()) {
            return null;
        }
        String firstRail = observations.get(0).rail();
        return observations.stream().allMatch(
                observation -> firstRail.equals(observation.rail()))
                ? firstRail
                : null;
    }

    private SettlementReconciliationResponse response(
            LedgerSettlementBatch batch,
            UUID reconciliationId,
            UUID submissionId,
            String inputDigest,
            ReconciliationCalculation calculation) {
        return new SettlementReconciliationResponse(
                reconciliationId,
                batch.getBatchId(),
                batch.getReferenceDate(),
                submissionId,
                inputDigest,
                batch.getSourceDigest(),
                calculation.expectedCount(),
                calculation.observedCount(),
                calculation.matchedCount(),
                calculation.expectedVolume(),
                calculation.observedVolume(),
                calculation.matchedVolume(),
                calculation.netVariance(),
                calculation.reconciled()
                        ? LedgerSettlementReconciliation.RECONCILED
                        : LedgerSettlementReconciliation.DIVERGENT,
                calculation.reconciled(),
                calculation.results());
    }

    private SettlementReconciliationResponse response(
            LedgerSettlementBatch batch,
            LedgerSettlementReconciliation reconciliation,
            List<LedgerSettlementReconciliationLine> lines) {
        List<SettlementReconciliationLineResult> results = lines.stream()
                .map(line -> new SettlementReconciliationLineResult(
                        line.getTransacaoId(),
                        line.getOutcome(),
                        line.getExpectedRail(),
                        line.getObservedRail(),
                        line.getExpectedAmount(),
                        line.getObservedAmount(),
                        line.getObservedCount(),
                        line.getVariance(),
                        line.getRiskAssessmentDigest()))
                .toList();
        return new SettlementReconciliationResponse(
                reconciliation.getReconciliationId(),
                batch.getBatchId(),
                batch.getReferenceDate(),
                reconciliation.getSubmissionId(),
                reconciliation.getInputDigest(),
                reconciliation.getSourceDigest(),
                reconciliation.getExpectedCount(),
                reconciliation.getObservedCount(),
                reconciliation.getMatchedCount(),
                reconciliation.getExpectedVolume(),
                reconciliation.getObservedVolume(),
                reconciliation.getMatchedVolume(),
                reconciliation.getNetVariance(),
                reconciliation.getStatus(),
                LedgerSettlementReconciliation.RECONCILED.equals(
                        reconciliation.getStatus()),
                results);
    }

    private BigDecimal sum(Collection<BigDecimal> values) {
        return values.stream()
                .reduce(ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.UNNECESSARY);
    }

    private BigDecimal zeroIfNull(BigDecimal value) {
        return value == null ? ZERO : value;
    }

    private String serialize(SettlementReconciliationResponse report) {
        try {
            return objectMapper.writeValueAsString(Map.of(
                    "schemaVersion", LedgerSettlementEventPublisher.SCHEMA_VERSION,
                    "eventType", LedgerSettlementEventPublisher.RECONCILIATION_EVENT_TYPE,
                    "reconciliation", report));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException(
                    "Nao foi possivel serializar o resultado da conciliacao.",
                    exception);
        }
    }

    private String serializePixMedRefund(
            PixMedRefundReconciliationRequest.Response response) {
        try {
            return objectMapper.writeValueAsString(Map.of(
                    "schemaVersion", "1.0",
                    "eventType", "PIX_MED_REFUND_RECONCILIATION_V1",
                    "reconciliation", response));
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException(
                    "Falha ao serializar conciliacao PIX MED",
                    exception);
        }
    }

    private void verifySignature(String message, String signature) {
        if (bankHmacSecret.isBlank()) {
            throw new IllegalStateException(
                    "A chave HMAC do parceiro bancario nao esta configurada.");
        }
        byte[] key = bankHmacSecret.getBytes(StandardCharsets.UTF_8);
        if (key.length < 32) {
            throw new IllegalStateException(
                    "A chave HMAC do parceiro bancario deve possuir ao menos 32 bytes.");
        }
        if (signature == null || !SIGNATURE_PATTERN.matcher(signature).matches()) {
            throw new BusinessException("Assinatura bancaria invalida");
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] expected = mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
            if (!MessageDigest.isEqual(expected, HexFormat.of().parseHex(signature))) {
                throw new BusinessException("Assinatura bancaria invalida");
            }
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(
                    "Nao foi possivel validar a assinatura bancaria.",
                    exception);
        }
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "O algoritmo de integridade SHA-256 nao esta disponivel.",
                    exception);
        }
    }

    private record NormalizedObservation(
            Long transactionId,
            String rail,
            BigDecimal amount) {
    }

    private record ReconciliationCalculation(
            int expectedCount,
            int observedCount,
            int matchedCount,
            BigDecimal expectedVolume,
            BigDecimal observedVolume,
            BigDecimal matchedVolume,
            BigDecimal netVariance,
            boolean reconciled,
            List<LedgerSettlementReconciliationLine> persistedLines,
            List<LedgerSettlementBatchItem> updatedItems,
            List<SettlementReconciliationLineResult> results) {
    }
}

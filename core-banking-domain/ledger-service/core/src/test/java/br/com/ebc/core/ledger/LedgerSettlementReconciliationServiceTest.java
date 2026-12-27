package br.com.ebc.core.ledger;

import br.com.ebc.core.common.exception.BusinessException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LedgerSettlementReconciliationServiceTest {

    private static final String BATCH_ID = "EBC-SETTLE-20261211";
    private static final String BANK_HMAC_SECRET =
            "test-only-bank-secret-value-longer-than-thirty-two-bytes";
    private static final LocalDate REFERENCE_DATE = LocalDate.of(2026, 12, 11);

    @Mock
    private LedgerSettlementBatchRepository batchRepository;

    @Mock
    private LedgerSettlementBatchItemRepository itemRepository;

    @Mock
    private LedgerSettlementReconciliationRepository reconciliationRepository;

    @Mock
    private LedgerSettlementReconciliationLineRepository lineRepository;

    @Mock
    private OutboxEventService outboxEventService;

    @Mock
    private JdbcTemplate jdbcTemplate;

    private final ObjectMapper objectMapper =
            new ObjectMapper().registerModule(new JavaTimeModule());
    private final AtomicReference<LedgerSettlementReconciliation> savedReconciliation =
            new AtomicReference<>();
    private final AtomicReference<List<LedgerSettlementReconciliationLine>> savedLines =
            new AtomicReference<>();
    private final AtomicReference<String> publishedPayload = new AtomicReference<>();
    private LedgerSettlementReconciliationService service;

    @BeforeEach
    void setUp() {
        service = new LedgerSettlementReconciliationService(
                batchRepository,
                itemRepository,
                reconciliationRepository,
                lineRepository,
                outboxEventService,
                jdbcTemplate,
                objectMapper,
                BANK_HMAC_SECRET);
        savedReconciliation.set(null);
        savedLines.set(null);
        publishedPayload.set(null);
    }

    @Test
    void confirmsMatchedStatementAndPublishesAuditableResult() throws Exception {
        List<LedgerSettlementBatchItem> items = expectedItems();
        LedgerSettlementBatch batch = batch(items);
        SettlementReconciliationRequest request = new SettlementReconciliationRequest(
                UUID.randomUUID(),
                List.of(
                        bankEntry(42L, "ted", "7.25"),
                        bankEntry(41L, "pix", "12.50")));
        prepare(batch, items, request);

        SettlementReconciliationResponse report =
                service.reconcile(BATCH_ID, request, signature("POST", request));

        assertTrue(report.reconciled());
        assertEquals(LedgerSettlementReconciliation.RECONCILED, report.status());
        assertEquals(2, report.expectedCount());
        assertEquals(2, report.observedCount());
        assertEquals(2, report.matchedCount());
        assertEquals(new BigDecimal("19.75"), report.expectedVolume());
        assertEquals(new BigDecimal("19.75"), report.observedVolume());
        assertEquals(new BigDecimal("19.75"), report.matchedVolume());
        assertEquals(new BigDecimal("0.00"), report.netVariance());
        assertTrue(items.stream().allMatch(item ->
                LedgerSettlementBatchItem.CONFERIDO.equals(item.getStatus())));
        assertTrue(savedLines.get().stream().allMatch(line ->
                report.reconciliationId().equals(line.getReconciliationId())));

        JsonNode event = objectMapper.readTree(publishedPayload.get());
        assertEquals(
                LedgerSettlementEventPublisher.RECONCILIATION_EVENT_TYPE,
                event.path("eventType").asText());
        assertEquals(2, event.path("reconciliation").path("matchedCount").asInt());
        verify(outboxEventService).enfileirar(
                eq(LedgerSettlementEventPublisher.RECONCILIATION_EVENT_TYPE),
                eq(batch.getId()),
                anyString());
    }

    @Test
    void reconcilesCardCentAndReturnsItsPersistedRiskEvidence() throws Exception {
        String riskDigest = "9".repeat(64);
        LedgerSettlementBatchItem card = item(
                51L, "CARD", "0.01", REFERENCE_DATE.atTime(23, 59));
        card.setRiskAssessmentDigest(riskDigest);
        List<LedgerSettlementBatchItem> items = List.of(card);
        LedgerSettlementBatch batch = batch(items);
        SettlementReconciliationRequest request = new SettlementReconciliationRequest(
                UUID.randomUUID(),
                List.of(bankEntry(51L, "CARD", "0.01")));
        prepare(batch, items, request);

        SettlementReconciliationResponse report =
                service.reconcile(BATCH_ID, request, signature("POST", request));

        assertTrue(report.reconciled());
        assertEquals(new BigDecimal("0.01"), report.matchedVolume());
        assertEquals(riskDigest, report.lines().get(0).riskAssessmentDigest());
        assertEquals(riskDigest, savedLines.get().get(0).getRiskAssessmentDigest());
        assertEquals(
                riskDigest,
                objectMapper.readTree(publishedPayload.get())
                        .path("reconciliation")
                        .path("lines")
                        .get(0)
                        .path("riskAssessmentDigest")
                        .asText());
    }

    @Test
    void persistsOneCentMedReconciliationAndPublishesItsOutboxEvent() {
        UUID submissionId = UUID.randomUUID();
        PixMedRefundReconciliationRequest request = medRequest(
                submissionId,
                1,
                1,
                "0.01",
                "0.01",
                "a".repeat(64));
        OutboxEvent outboxEvent = new OutboxEvent();
        outboxEvent.setId(UUID.randomUUID());
        doReturn(List.of()).when(jdbcTemplate).query(
                anyString(),
                any(RowMapper.class),
                any(Object[].class));
        when(outboxEventService.enfileirar(
                eq("PIX_MED_REFUND_RECONCILIATION_V1"),
                any(Long.class),
                anyString())).thenReturn(outboxEvent);
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(1);

        PixMedRefundReconciliationRequest.Response result =
                service.reconcilePixMedRefunds(request, medSignature(request));

        assertTrue(result.reconciled());
        assertEquals(1, result.expectedCount());
        assertEquals(1, result.observedCount());
        assertEquals(new BigDecimal("0.01"), result.expectedVolume());
        assertEquals(new BigDecimal("0.00"), result.netVariance());
        verify(outboxEventService).enfileirar(
                eq("PIX_MED_REFUND_RECONCILIATION_V1"),
                any(Long.class),
                anyString());
        verify(jdbcTemplate).update(anyString(), any(Object[].class));
    }

    @Test
    void persistsEvidenceObjectAndBindsItToSubmissionDigest() throws Exception {
        UUID submissionId = UUID.randomUUID();
        String objectDigest = "d".repeat(64);
        String objectKey = "settlements/pix-med/reference_date=2026-12-11/"
                + "batch=med-20261211/" + objectDigest + ".jsonl";
        PixMedRefundReconciliationRequest request = medRequest(
                submissionId,
                1,
                1,
                "0.01",
                "0.01",
                "e".repeat(64),
                objectKey,
                objectDigest);
        OutboxEvent outboxEvent = new OutboxEvent();
        outboxEvent.setId(UUID.randomUUID());
        doReturn(List.of()).when(jdbcTemplate).query(
                anyString(),
                any(RowMapper.class),
                any(Object[].class));
        when(outboxEventService.enfileirar(
                eq("PIX_MED_REFUND_RECONCILIATION_V1"),
                any(Long.class),
                anyString())).thenAnswer(invocation -> {
                    publishedPayload.set(invocation.getArgument(2));
                    return outboxEvent;
                });
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenAnswer(invocation -> {
                    Object[] parameters = invocation.getArguments();
                    String statement = (String) parameters[0];
            assertTrue(statement.contains("evidence_object_key"));
                    assertEquals(objectKey, parameters[13]);
                    assertEquals(objectDigest, parameters[14]);
            return 1;
        });

        PixMedRefundReconciliationRequest.Response result =
                service.reconcilePixMedRefunds(request, medSignature(request));
        JsonNode outbox = objectMapper.readTree(publishedPayload.get());

        assertTrue(result.reconciled());
        assertEquals(objectKey, result.evidenceObjectKey());
        assertEquals(objectDigest, result.evidenceObjectSha256());
        assertEquals(
                objectKey,
                outbox.path("reconciliation").path("evidenceObjectKey").asText());
        assertEquals(
                objectDigest,
                outbox.path("reconciliation").path("evidenceObjectSha256").asText());
        PixMedRefundReconciliationRequest invalid = medRequest(
                submissionId,
                1,
                1,
                "0.01",
                "0.01",
                "e".repeat(64),
                "settlements/pix-med/reference_date=2026-12-12/"
                        + "batch=med-20261211/" + objectDigest + ".jsonl",
                objectDigest);
        assertThrows(
                BusinessException.class,
                () -> service.reconcilePixMedRefunds(invalid, medSignature(invalid)));
        verify(outboxEventService, times(1)).enfileirar(
                eq("PIX_MED_REFUND_RECONCILIATION_V1"),
                any(Long.class),
                anyString());
    }

    @Test
    void retriesTheSameMedSubmissionWithoutCreatingAnotherOutboxEvent() {
        UUID submissionId = UUID.randomUUID();
        PixMedRefundReconciliationRequest request = medRequest(
                submissionId,
                null,
                1,
                "0.01",
                "0.01",
                "b".repeat(64));
        PixMedRefundReconciliationRequest.Response existing =
                new PixMedRefundReconciliationRequest.Response(
                        UUID.randomUUID(),
                        submissionId,
                        request.referenceDate(),
                        null,
                        1,
                        new BigDecimal("0.01"),
                        new BigDecimal("0.01"),
                        new BigDecimal("0.00"),
                        request.sourceDigest(),
                        request.inputDigest(),
                        "RECONCILED",
                        true);
        doReturn(List.of(existing)).when(jdbcTemplate).query(
                anyString(),
                any(RowMapper.class),
                any(Object[].class));

        PixMedRefundReconciliationRequest.Response result =
                service.reconcilePixMedRefunds(request, medSignature(request));

        assertEquals(existing, result);
        verify(outboxEventService, never()).enfileirar(
                eq("PIX_MED_REFUND_RECONCILIATION_V1"),
                any(Long.class),
                anyString());
        verify(jdbcTemplate, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void recordsAOneCentMedVarianceAsDivergent() {
        UUID submissionId = UUID.randomUUID();
        PixMedRefundReconciliationRequest request = medRequest(
                submissionId,
                2,
                1,
                "0.02",
                "0.01",
                "c".repeat(64));
        OutboxEvent outboxEvent = new OutboxEvent();
        outboxEvent.setId(UUID.randomUUID());
        doReturn(List.of()).when(jdbcTemplate).query(
                anyString(),
                any(RowMapper.class),
                any(Object[].class));
        when(outboxEventService.enfileirar(
                eq("PIX_MED_REFUND_RECONCILIATION_V1"),
                any(Long.class),
                anyString())).thenReturn(outboxEvent);
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(1);

        PixMedRefundReconciliationRequest.Response result =
                service.reconcilePixMedRefunds(request, medSignature(request));

        assertFalse(result.reconciled());
        assertEquals("DIVERGENT", result.status());
        assertEquals(new BigDecimal("0.01"), result.netVariance());
    }

    @Test
    void acceptsWorkerMoneyStringsWithoutBinaryFloatingPointConversion() throws Exception {
        UUID submissionId = UUID.randomUUID();
        SettlementReconciliationRequest request = objectMapper.readValue(
                """
                        {
                          "submissionId": "%s",
                          "entries": [
                            {
                              "transactionId": 41,
                              "rail": "PIX",
                              "amount": "12.50"
                            }
                          ]
                        }
                        """.formatted(submissionId),
                SettlementReconciliationRequest.class);

        assertEquals(submissionId, request.submissionId());
        assertEquals(new BigDecimal("12.50"), request.entries().get(0).amount());
    }

    @Test
    void persistsMissingAndAmountDivergencesWithoutBalancingAwayVariance() {
        List<LedgerSettlementBatchItem> items = expectedItems();
        LedgerSettlementBatch batch = batch(items);
        SettlementReconciliationRequest request = new SettlementReconciliationRequest(
                UUID.randomUUID(),
                List.of(
                        bankEntry(41L, "PIX", "12.60"),
                        bankEntry(99L, "TED", "1.00")));
        prepare(batch, items, request);

        SettlementReconciliationResponse report =
                service.reconcile(BATCH_ID, request, signature("POST", request));

        assertFalse(report.reconciled());
        assertEquals(LedgerSettlementReconciliation.DIVERGENT, report.status());
        assertEquals(0, report.matchedCount());
        assertEquals(new BigDecimal("19.75"), report.expectedVolume());
        assertEquals(new BigDecimal("13.60"), report.observedVolume());
        assertEquals(new BigDecimal("6.15"), report.netVariance());
        assertEquals(
                LedgerSettlementReconciliationLine.AMOUNT_MISMATCH,
                lineFor(report, 41L).outcome());
        assertEquals(
                LedgerSettlementReconciliationLine.MISSING_BANK,
                lineFor(report, 42L).outcome());
        assertEquals(
                LedgerSettlementReconciliationLine.MISSING_INTERNAL,
                lineFor(report, 99L).outcome());
        assertTrue(items.stream().allMatch(item ->
                LedgerSettlementBatchItem.INCLUSO.equals(item.getStatus())));
    }

    @Test
    void treatsDuplicateBankReferencesAsDivergentAndRetainsTheirTotal() {
        List<LedgerSettlementBatchItem> items = expectedItems();
        LedgerSettlementBatch batch = batch(items);
        SettlementReconciliationRequest request = new SettlementReconciliationRequest(
                UUID.randomUUID(),
                List.of(
                        bankEntry(41L, "PIX", "12.50"),
                        bankEntry(41L, "PIX", "12.50"),
                        bankEntry(42L, "TED", "7.25")));
        prepare(batch, items, request);

        SettlementReconciliationResponse report =
                service.reconcile(BATCH_ID, request, signature("POST", request));

        assertFalse(report.reconciled());
        assertEquals(3, report.observedCount());
        assertEquals(1, report.matchedCount());
        assertEquals(new BigDecimal("32.25"), report.observedVolume());
        assertEquals(new BigDecimal("-12.50"), report.netVariance());
        assertEquals(
                LedgerSettlementReconciliationLine.DUPLICATE_REFERENCE,
                lineFor(report, 41L).outcome());
        assertEquals(2, lineFor(report, 41L).observedCount());
    }

    @Test
    void repeatedSubmissionIsIdempotentAndCannotChangeItsStatement() {
        List<LedgerSettlementBatchItem> items = expectedItems();
        LedgerSettlementBatch batch = batch(items);
        SettlementReconciliationRequest request = new SettlementReconciliationRequest(
                UUID.randomUUID(),
                List.of(
                        bankEntry(41L, "PIX", "12.50"),
                        bankEntry(42L, "TED", "7.25")));
        prepare(batch, items, request);

        SettlementReconciliationResponse first =
                service.reconcile(BATCH_ID, request, signature("POST", request));
        when(reconciliationRepository.findByBatchIdAndSubmissionId(
                batch.getId(), request.submissionId()))
                .thenReturn(Optional.of(savedReconciliation.get()));
        when(lineRepository.findByReconciliationIdOrderByTransacaoIdAsc(
                first.reconciliationId())).thenReturn(savedLines.get());

        SettlementReconciliationResponse repeated =
                service.reconcile(BATCH_ID, request, signature("POST", request));

        assertEquals(first, repeated);
        SettlementReconciliationRequest changed = new SettlementReconciliationRequest(
                request.submissionId(),
                List.of(
                        bankEntry(41L, "PIX", "12.51"),
                        bankEntry(42L, "TED", "7.25")));
        assertThrows(BusinessException.class,
                () -> service.reconcile(
                        BATCH_ID, changed, signature("POST", changed)));
        verify(outboxEventService, times(1)).enfileirar(
                eq(LedgerSettlementEventPublisher.RECONCILIATION_EVENT_TYPE),
                eq(batch.getId()),
                anyString());
    }

    @Test
    void refusesReplayWhenPersistedSubmissionReferencesAnotherBatchFingerprint() {
        List<LedgerSettlementBatchItem> items = expectedItems();
        LedgerSettlementBatch batch = batch(items);
        SettlementReconciliationRequest request = new SettlementReconciliationRequest(
                UUID.randomUUID(),
                List.of(
                        bankEntry(41L, "PIX", "12.50"),
                        bankEntry(42L, "TED", "7.25")));
        prepare(batch, items, request);
        service.reconcile(BATCH_ID, request, signature("POST", request));
        savedReconciliation.get().setSourceDigest("f".repeat(64));
        when(reconciliationRepository.findByBatchIdAndSubmissionId(
                batch.getId(), request.submissionId()))
                .thenReturn(Optional.of(savedReconciliation.get()));

        assertThrows(
                IllegalStateException.class,
                () -> service.reconcile(BATCH_ID, request, signature("POST", request)));
    }

    @Test
    void rejectsUnsupportedRailsBeforeReadingTheBatch() {
        SettlementReconciliationRequest request = new SettlementReconciliationRequest(
                UUID.randomUUID(),
                List.of(bankEntry(41L, "SWIFT", "12.50")));

        assertThrows(BusinessException.class,
                () -> service.reconcile(BATCH_ID, request, signature("POST", request)));

        verify(batchRepository, never()).findByBatchIdForUpdate(anyString());
        verify(outboxEventService, never()).enfileirar(anyString(), any(), anyString());
    }

    @Test
    void rejectsForgedPartnerSignatureBeforeReadingTheBatch() {
        SettlementReconciliationRequest request = new SettlementReconciliationRequest(
                UUID.randomUUID(),
                List.of(bankEntry(41L, "PIX", "12.50")));

        assertThrows(BusinessException.class,
                () -> service.reconcile(BATCH_ID, request, "0".repeat(64)));

        verify(batchRepository, never()).findByBatchIdForUpdate(anyString());
        verify(outboxEventService, never()).enfileirar(anyString(), any(), anyString());
    }

    @Test
    void rejectsAggregateBankVolumeOutsideThePersistedPrecision() {
        SettlementReconciliationRequest request = new SettlementReconciliationRequest(
                UUID.randomUUID(),
                List.of(
                        bankEntry(41L, "PIX", "9999999999999999.99"),
                        bankEntry(42L, "TED", "9999999999999999.99")));

        assertThrows(BusinessException.class,
                () -> service.reconcile(BATCH_ID, request, signature("POST", request)));

        verify(batchRepository, never()).findByBatchIdForUpdate(anyString());
        verify(outboxEventService, never()).enfileirar(anyString(), any(), anyString());
    }

    @Test
    void returnsPersistedReportOnlyWithBatchBoundSignature() {
        List<LedgerSettlementBatchItem> items = expectedItems();
        LedgerSettlementBatch batch = batch(items);
        SettlementReconciliationRequest request = new SettlementReconciliationRequest(
                UUID.randomUUID(),
                List.of(
                        bankEntry(41L, "PIX", "12.50"),
                        bankEntry(42L, "TED", "7.25")));
        prepare(batch, items, request);
        SettlementReconciliationResponse submitted =
                service.reconcile(BATCH_ID, request, signature("POST", request));
        when(batchRepository.findByBatchId(BATCH_ID)).thenReturn(Optional.of(batch));
        when(reconciliationRepository.findByReconciliationIdAndBatchId(
                submitted.reconciliationId(), batch.getId()))
                .thenReturn(Optional.of(savedReconciliation.get()));
        when(lineRepository.findByReconciliationIdOrderByTransacaoIdAsc(
                submitted.reconciliationId())).thenReturn(savedLines.get());

        SettlementReconciliationResponse retrieved = service.get(
                BATCH_ID,
                submitted.reconciliationId(),
                readSignature(submitted.reconciliationId()));

        assertEquals(submitted, retrieved);
    }

    @Test
    void recoversPersistedSubmissionAfterAnUncertainPartnerResponse() {
        List<LedgerSettlementBatchItem> items = expectedItems();
        LedgerSettlementBatch batch = batch(items);
        SettlementReconciliationRequest request = new SettlementReconciliationRequest(
                UUID.randomUUID(),
                List.of(
                        bankEntry(41L, "PIX", "12.50"),
                        bankEntry(42L, "TED", "7.25")));
        prepare(batch, items, request);
        SettlementReconciliationResponse submitted =
                service.reconcile(BATCH_ID, request, signature("POST", request));
        when(batchRepository.findByBatchId(BATCH_ID)).thenReturn(Optional.of(batch));
        when(reconciliationRepository.findByBatchIdAndSubmissionId(
                batch.getId(), request.submissionId()))
                .thenReturn(Optional.of(savedReconciliation.get()));
        when(lineRepository.findByReconciliationIdOrderByTransacaoIdAsc(
                submitted.reconciliationId())).thenReturn(savedLines.get());

        SettlementReconciliationResponse recovered = service.getBySubmissionId(
                BATCH_ID,
                request.submissionId(),
                signature("GET", request));

        assertEquals(submitted, recovered);
    }

    @Test
    void rejectsSubmissionRecoveryWithoutItsPartnerSignature() {
        UUID submissionId = UUID.randomUUID();

        assertThrows(BusinessException.class,
                () -> service.getBySubmissionId(BATCH_ID, submissionId, "0".repeat(64)));

        verify(batchRepository, never()).findByBatchId(anyString());
        verify(reconciliationRepository, never())
                .findByBatchIdAndSubmissionId(any(), any());
    }

    @Test
    void reportsMissingSubmissionAsNotFoundForSafeWorkerRetry() {
        UUID submissionId = UUID.randomUUID();
        LedgerSettlementBatch batch = batch(expectedItems());
        when(batchRepository.findByBatchId(BATCH_ID)).thenReturn(Optional.of(batch));
        when(reconciliationRepository.findByBatchIdAndSubmissionId(
                batch.getId(), submissionId))
                .thenReturn(Optional.empty());

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.getBySubmissionId(
                        BATCH_ID,
                        submissionId,
                        hmac("GET\n" + BATCH_ID + "\n" + submissionId)));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
    }

    @Test
    void rejectsReconciliationWhenPersistedBatchFingerprintDoesNotMatchItsItems() {
        List<LedgerSettlementBatchItem> items = expectedItems();
        LedgerSettlementBatch batch = batch(items);
        batch.setSourceDigest("f".repeat(64));
        SettlementReconciliationRequest request = new SettlementReconciliationRequest(
                UUID.randomUUID(),
                List.of(bankEntry(41L, "PIX", "12.50")));
        when(batchRepository.findByBatchIdForUpdate(BATCH_ID))
                .thenReturn(Optional.of(batch));
        when(reconciliationRepository.findByBatchIdAndSubmissionId(
                batch.getId(), request.submissionId()))
                .thenReturn(Optional.empty());
        when(itemRepository.findByBatchIdOrderByTransacaoIdAsc(batch.getId()))
                .thenReturn(items);

        assertThrows(IllegalStateException.class,
                () -> service.reconcile(BATCH_ID, request, signature("POST", request)));

        verify(outboxEventService, never()).enfileirar(anyString(), any(), anyString());
        verify(reconciliationRepository, never()).save(any());
    }

    @Test
    void refusesToReconcileAnUnpublishedBatch() {
        List<LedgerSettlementBatchItem> items = expectedItems();
        LedgerSettlementBatch batch = batch(items);
        batch.setStatus(LedgerSettlementBatch.ENFILEIRADO);
        SettlementReconciliationRequest request = new SettlementReconciliationRequest(
                UUID.randomUUID(), List.of());
        when(batchRepository.findByBatchIdForUpdate(BATCH_ID))
                .thenReturn(Optional.of(batch));

        assertThrows(BusinessException.class,
                () -> service.reconcile(
                        BATCH_ID, request, signature("POST", request)));

        verify(itemRepository, never()).findByBatchIdOrderByTransacaoIdAsc(batch.getId());
        verify(outboxEventService, never()).enfileirar(anyString(), any(), anyString());
    }

    @Test
    void reconcilesHighVolumeBatchWithoutLosingCountOrVolume() {
        int transactionCount = 3000;
        List<LedgerSettlementBatchItem> items = new ArrayList<>(transactionCount);
        List<SettlementBankEntry> observations = new ArrayList<>(transactionCount);
        for (long transactionId = 1; transactionId <= transactionCount; transactionId++) {
            String rail = transactionId % 2 == 0 ? "TED" : "PIX";
            LocalDateTime settledAt = REFERENCE_DATE.atStartOfDay()
                    .plusSeconds(transactionId);
            items.add(item(transactionId, rail, "0.01", settledAt));
            observations.add(bankEntry(transactionId, rail, "0.01"));
        }
        LedgerSettlementBatch batch = batch(items);
        SettlementReconciliationRequest request = new SettlementReconciliationRequest(
                UUID.randomUUID(), observations);
        prepare(batch, items, request);

        SettlementReconciliationResponse report =
                service.reconcile(BATCH_ID, request, signature("POST", request));

        assertTrue(report.reconciled());
        assertEquals(transactionCount, report.expectedCount());
        assertEquals(transactionCount, report.observedCount());
        assertEquals(transactionCount, report.matchedCount());
        assertEquals(new BigDecimal("30.00"), report.expectedVolume());
        assertEquals(new BigDecimal("30.00"), report.matchedVolume());
        assertEquals(transactionCount, report.lines().size());
    }

    private void prepare(
            LedgerSettlementBatch batch,
            List<LedgerSettlementBatchItem> items,
            SettlementReconciliationRequest request) {
        when(batchRepository.findByBatchIdForUpdate(BATCH_ID))
                .thenReturn(Optional.of(batch));
        when(reconciliationRepository.findByBatchIdAndSubmissionId(
                batch.getId(), request.submissionId()))
                .thenReturn(Optional.empty());
        when(itemRepository.findByBatchIdOrderByTransacaoIdAsc(batch.getId()))
                .thenReturn(items);
        when(reconciliationRepository.save(any())).thenAnswer(invocation -> {
            LedgerSettlementReconciliation reconciliation = invocation.getArgument(0);
            savedReconciliation.set(reconciliation);
            return reconciliation;
        });
        when(lineRepository.saveAll(anyList())).thenAnswer(invocation -> {
            List<LedgerSettlementReconciliationLine> lines = invocation.getArgument(0);
            savedLines.set(List.copyOf(lines));
            return lines;
        });
        when(itemRepository.saveAll(anyList())).thenAnswer(
                invocation -> invocation.getArgument(0));
        OutboxEvent event = new OutboxEvent();
        event.setId(UUID.randomUUID());
        when(outboxEventService.enfileirar(
                eq(LedgerSettlementEventPublisher.RECONCILIATION_EVENT_TYPE),
                eq(batch.getId()),
                anyString()))
                .thenAnswer(invocation -> {
                    publishedPayload.set(invocation.getArgument(2));
                    return event;
                });
    }

    private List<LedgerSettlementBatchItem> expectedItems() {
        return List.of(
                item(41L, "PIX", "12.50", REFERENCE_DATE.atTime(10, 15)),
                item(42L, "TED", "7.25", REFERENCE_DATE.atTime(11, 20)));
    }

    private LedgerSettlementBatchItem item(
            Long transactionId,
            String rail,
            String amount,
            LocalDateTime settledAt) {
        LedgerSettlementBatchItem item = new LedgerSettlementBatchItem();
        item.setBatchId(71L);
        item.setTransacaoId(transactionId);
        item.setRail(rail);
        item.setAmount(new BigDecimal(amount));
        item.setSettledAt(settledAt);
        item.setStatus(LedgerSettlementBatchItem.INCLUSO);
        return item;
    }

    private SettlementBankEntry bankEntry(Long transactionId, String rail, String amount) {
        return new SettlementBankEntry(transactionId, rail, new BigDecimal(amount));
    }

    private LedgerSettlementBatch batch(List<LedgerSettlementBatchItem> items) {
        LedgerSettlementBatch batch = new LedgerSettlementBatch();
        batch.setId(71L);
        batch.setBatchId(BATCH_ID);
        batch.setReferenceDate(REFERENCE_DATE);
        batch.setTransactionCount(items.size());
        batch.setSettledVolume(items.stream()
                .map(LedgerSettlementBatchItem::getAmount)
                .reduce(new BigDecimal("0.00"), BigDecimal::add));
        batch.setSourceDigest(sourceDigest(items));
        batch.setStatus(LedgerSettlementBatch.PUBLICADO);
        return batch;
    }

    private String sourceDigest(List<LedgerSettlementBatchItem> items) {
        String canonical = items.stream()
                .sorted(java.util.Comparator.comparing(
                        LedgerSettlementBatchItem::getTransacaoId))
                .map(item -> item.getTransacaoId()
                        + "|" + item.getRail()
                        + "|" + item.getAmount().toPlainString()
                        + "|" + item.getSettledAt()
                        + (item.getRiskAssessmentDigest() == null
                                ? ""
                                : "|risk:" + item.getRiskAssessmentDigest()))
                .reduce((first, second) -> first + "\n" + second)
                .orElse("");
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                result.append(Character.forDigit((value >> 4) & 0x0f, 16));
                result.append(Character.forDigit(value & 0x0f, 16));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private String signature(
            String method,
            SettlementReconciliationRequest request) {
        String inputDigest = request.entries().stream()
                .map(entry -> new NormalizedBankEntry(
                        entry.transactionId(),
                        entry.rail().trim().toUpperCase(java.util.Locale.ROOT),
                        entry.amount().setScale(2).toPlainString()))
                .sorted(java.util.Comparator.comparingLong(NormalizedBankEntry::transactionId)
                        .thenComparing(NormalizedBankEntry::rail)
                        .thenComparing(NormalizedBankEntry::amount))
                .map(entry -> entry.transactionId()
                        + "|" + entry.rail() + "|" + entry.amount())
                .reduce((first, second) -> first + "\n" + second)
                .orElse("");
        String digest = sha256(inputDigest);
        String message = method + "\n" + BATCH_ID + "\n" + request.submissionId();
        if ("POST".equals(method)) {
            message += "\n" + digest;
        }
        return hmac(message);
    }

    private PixMedRefundReconciliationRequest medRequest(
            UUID submissionId,
            Integer expectedCount,
            int observedCount,
            String expectedVolume,
            String observedVolume,
            String sourceDigest) {
        return medRequest(
                submissionId,
                expectedCount,
                observedCount,
                expectedVolume,
                observedVolume,
                sourceDigest,
                null,
                null);
    }

    private PixMedRefundReconciliationRequest medRequest(
            UUID submissionId,
            Integer expectedCount,
            int observedCount,
            String expectedVolume,
            String observedVolume,
            String sourceDigest,
            String evidenceObjectKey,
            String evidenceObjectSha256) {
        LocalDate referenceDate = LocalDate.of(2026, 12, 11);
        BigDecimal expected = new BigDecimal(expectedVolume).setScale(2);
        BigDecimal observed = new BigDecimal(observedVolume).setScale(2);
        String canonical = String.join("\n",
                referenceDate.toString(),
                submissionId.toString(),
                expectedCount == null ? "" : expectedCount.toString(),
                Integer.toString(observedCount),
                expected.toPlainString(),
                observed.toPlainString(),
                sourceDigest);
        if (evidenceObjectKey != null) {
            canonical += "\n" + evidenceObjectKey + "\n" + evidenceObjectSha256;
        }
        return new PixMedRefundReconciliationRequest(
                submissionId,
                referenceDate,
                expectedCount,
                observedCount,
                expected,
                observed,
                sourceDigest,
                sha256(canonical),
                evidenceObjectKey,
                evidenceObjectSha256);
    }

    private String medSignature(PixMedRefundReconciliationRequest request) {
        return hmac("POST\n" + request.referenceDate() + "\n"
                + request.submissionId() + "\n" + request.inputDigest());
    }

    private String readSignature(UUID reconciliationId) {
        return hmac("GET\n" + BATCH_ID + "\n" + reconciliationId);
    }

    private String hmac(String message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(
                    BANK_HMAC_SECRET.getBytes(StandardCharsets.UTF_8),
                    "HmacSHA256"));
            byte[] signature = mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(signature.length * 2);
            for (byte value : signature) {
                result.append(Character.forDigit((value >> 4) & 0x0f, 16));
                result.append(Character.forDigit(value & 0x0f, 16));
            }
            return result.toString();
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(digest.length * 2);
            for (byte item : digest) {
                result.append(Character.forDigit((item >> 4) & 0x0f, 16));
                result.append(Character.forDigit(item & 0x0f, 16));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private SettlementReconciliationLineResult lineFor(
            SettlementReconciliationResponse response,
            long transactionId) {
        return response.lines().stream()
                .filter(line -> line.transactionId() == transactionId)
                .findFirst()
                .orElseThrow();
    }

    private record NormalizedBankEntry(Long transactionId, String rail, String amount) {
    }
}

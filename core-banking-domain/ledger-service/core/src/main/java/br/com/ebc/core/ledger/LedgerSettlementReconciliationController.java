// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/ledger/settlement-batches")
public class LedgerSettlementReconciliationController {

    private final LedgerSettlementReconciliationService reconciliationService;

    public LedgerSettlementReconciliationController(
            LedgerSettlementReconciliationService reconciliationService) {
        this.reconciliationService = reconciliationService;
    }

    @PostMapping("/{batchId}/reconciliations")
    public SettlementReconciliationResponse reconcile(
            @PathVariable String batchId,
            @RequestHeader("X-Settlement-Signature") String signature,
            @RequestBody SettlementReconciliationRequest request) {
        return reconciliationService.reconcile(batchId, request, signature);
    }

    @GetMapping("/{batchId}/reconciliations/{reconciliationId}")
    public SettlementReconciliationResponse get(
            @PathVariable String batchId,
            @PathVariable UUID reconciliationId,
            @RequestHeader("X-Settlement-Signature") String signature) {
        return reconciliationService.get(batchId, reconciliationId, signature);
    }

    @GetMapping("/{batchId}/reconciliations/submissions/{submissionId}")
    public SettlementReconciliationResponse getBySubmissionId(
            @PathVariable String batchId,
            @PathVariable UUID submissionId,
            @RequestHeader("X-Settlement-Signature") String signature) {
        return reconciliationService.getBySubmissionId(
                batchId, submissionId, signature);
    }
}

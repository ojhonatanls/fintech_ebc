// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/ledger/pix-med-refund-reconciliations")
public class PixMedRefundReconciliationController {

    private final LedgerSettlementReconciliationService reconciliationService;

    public PixMedRefundReconciliationController(
            LedgerSettlementReconciliationService reconciliationService) {
        this.reconciliationService = reconciliationService;
    }

    @PostMapping
    public PixMedRefundReconciliationRequest.Response reconcile(
            @RequestHeader("X-Pix-Med-Signature") String signature,
            @RequestBody PixMedRefundReconciliationRequest request) {
        return reconciliationService.reconcilePixMedRefunds(request, signature);
    }
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.pix;

import br.com.ebc.pix.engine.PixMedRefundProcessor.RefundReason;

import java.math.BigDecimal;

public record PixDevolucaoRequest(
        String originalEndToEndId,
        String refundId,
        BigDecimal valor,
        RefundReason motivo) {
}

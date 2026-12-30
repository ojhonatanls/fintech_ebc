// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.pix;

import br.com.ebc.pix.engine.PixMedRefundProcessor.RefundReason;
import br.com.ebc.pix.engine.PixMedRefundProcessor.RefundStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record PixDevolucaoResponse(
        String originalEndToEndId,
        String refundId,
        Long transacaoOriginalId,
        Long transacaoDevolucaoId,
        BigDecimal valor,
        RefundReason motivo,
        RefundStatus status,
        LocalDateTime criadaEm) {
}

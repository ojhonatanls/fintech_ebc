// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.pix;

import java.time.LocalDateTime;
import java.util.UUID;

public record PixKeyResponse(
        UUID chaveId,
        String tipo,
        String valor,
        Long contaId,
        String status,
        LocalDateTime criadaEm,
        LocalDateTime removidaEm) {
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.pix.engine;

import java.time.LocalDateTime;

public class PixResponse {
    private final String endToEndId;
    private final String status;
    private final LocalDateTime processedAt;

    public PixResponse(String endToEndId, String status, LocalDateTime processedAt) {
        this.endToEndId = endToEndId;
        this.status = status;
        this.processedAt = processedAt;
    }

    public String getEndToEndId() {
        return endToEndId;
    }

    public String getStatus() {
        return status;
    }

    public LocalDateTime getProcessedAt() {
        return processedAt;
    }
}

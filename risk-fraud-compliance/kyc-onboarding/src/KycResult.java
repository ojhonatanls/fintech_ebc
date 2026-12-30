// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.kyc;

public class KycResult {
    private final boolean approved;
    private final String statusMessage;

    public KycResult(boolean approved, String statusMessage) {
        this.approved = approved;
        this.statusMessage = statusMessage;
    }

    public boolean isApproved() {
        return approved;
    }

    public String getStatusMessage() {
        return statusMessage;
    }
}

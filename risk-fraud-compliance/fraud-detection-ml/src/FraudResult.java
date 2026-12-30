// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.fraud.ml;

public class FraudResult {
    private final double score;
    private final String reasons;

    public FraudResult(double score, String reasons) {
        this.score = score;
        this.reasons = reasons;
    }

    public boolean isBlocked() {
        return score >= 0.85;
    }

    public double getScore() {
        return score;
    }

    public String getReasons() {
        return reasons;
    }
}

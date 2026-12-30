// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

public record OutboxQueueSnapshot(
        long pending,
        long processing,
        long published,
        long deadLetter) {

    public long total() {
        return pending + processing + published + deadLetter;
    }

    public boolean hasUndeliveredEvents() {
        return pending > 0 || processing > 0 || deadLetter > 0;
    }
}

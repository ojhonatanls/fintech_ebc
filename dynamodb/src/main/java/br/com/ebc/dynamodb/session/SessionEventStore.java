// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.dynamodb.session;

public interface SessionEventStore {

    ApplyResult apply(SessionLifecycleEvent event);

    enum ApplyResult {
        APPLIED,
        DUPLICATE,
        STALE
    }
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface OutboxEventAttemptRepository
        extends JpaRepository<OutboxEventAttempt, Long> {

    List<OutboxEventAttempt> findByEventIdOrderByIdAsc(UUID eventId);
}

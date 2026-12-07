package br.com.ebc.core.ledger;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface OutboxEventAttemptRepository
        extends JpaRepository<OutboxEventAttempt, Long> {

    List<OutboxEventAttempt> findByEventIdOrderByIdAsc(UUID eventId);
}

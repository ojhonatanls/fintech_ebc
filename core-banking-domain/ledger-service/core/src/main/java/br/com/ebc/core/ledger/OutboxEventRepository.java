// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from OutboxEvent e "
            + "where (e.status = 'PENDENTE' and e.availableAt <= :agora) "
            + "or (e.status = 'PROCESSANDO' and e.leaseUntil <= :agora) "
            + "order by e.createdAt asc")
    List<OutboxEvent> buscarPendentesParaProcessar(
            @Param("agora") LocalDateTime agora,
            Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from OutboxEvent e where e.id = :id")
    Optional<OutboxEvent> buscarPorIdComBloqueio(@Param("id") UUID id);

    long countByStatus(String status);

    Page<OutboxEvent> findByStatusOrderByDeadLetteredAtAsc(
            String status,
            Pageable pageable);
}

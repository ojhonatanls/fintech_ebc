// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.cartao;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FaturaCartaoRepository extends JpaRepository<FaturaCartao, Long> {

    Optional<FaturaCartao> findByCartaoIdAndPeriodoInicioAndPeriodoFim(
            Long cartaoId,
            LocalDate periodoInicio,
            LocalDate periodoFim);

    List<FaturaCartao> findByCartaoIdOrderByPeriodoFimDesc(Long cartaoId);

    List<FaturaCartao> findByCartaoIdAndStatusInOrderByPeriodoFimDesc(
            Long cartaoId, List<String> status);

    Optional<FaturaCartao> findFirstByCartaoIdAndStatusInOrderByPeriodoFimDesc(
            Long cartaoId, List<String> status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from FaturaCartao f where f.faturaId = :faturaId")
    Optional<FaturaCartao> findByFaturaIdForUpdate(@Param("faturaId") UUID faturaId);

    Optional<FaturaCartao> findByFaturaId(UUID faturaId);
}

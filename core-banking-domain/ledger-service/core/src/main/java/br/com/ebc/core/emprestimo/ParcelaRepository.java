// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.emprestimo;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface ParcelaRepository extends JpaRepository<Parcela, Long> {
    List<Parcela> findByDataVencimentoBeforeAndStatus(LocalDate data, String status);

    List<Parcela> findByEmprestimoIdOrderByNumeroParcela(Long emprestimoId);

    long countByEmprestimoIdAndStatusIn(Long emprestimoId, List<String> status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Parcela p where p.id = :parcelaId and p.emprestimoId = :emprestimoId")
    Optional<Parcela> findByIdAndEmprestimoIdForUpdate(
            @Param("parcelaId") Long parcelaId,
            @Param("emprestimoId") Long emprestimoId);
}

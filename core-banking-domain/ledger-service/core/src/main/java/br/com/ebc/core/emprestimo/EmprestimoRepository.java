// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.emprestimo;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface EmprestimoRepository extends JpaRepository<Emprestimo, Long> {
    List<Emprestimo> findByClienteId(Long clienteId);
    Optional<Emprestimo> findByIdAndClienteId(Long id, Long clienteId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Emprestimo e where e.id = :emprestimoId and e.clienteId = :clienteId")
    Optional<Emprestimo> findByIdAndClienteIdForUpdate(
            @Param("emprestimoId") Long emprestimoId,
            @Param("clienteId") Long clienteId);
}

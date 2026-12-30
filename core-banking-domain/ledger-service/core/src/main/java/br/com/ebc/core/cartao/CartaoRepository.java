// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.cartao;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface CartaoRepository extends JpaRepository<Cartao, Long> {
    List<Cartao> findByClienteId(Long clienteId);
    Cartao findByNumero(String numero);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Cartao c where c.numero = :numero")
    Optional<Cartao> findByNumeroForUpdate(@Param("numero") String numero);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Cartao c where c.id = :cartaoId and c.clienteId = :clienteId")
    Optional<Cartao> findByIdAndClienteIdForUpdate(
            @Param("cartaoId") Long cartaoId,
            @Param("clienteId") Long clienteId);

    Optional<Cartao> findByIdAndClienteId(Long cartaoId, Long clienteId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Cartao c where c.id = :cartaoId")
    Optional<Cartao> findByIdForUpdate(@Param("cartaoId") Long cartaoId);
}

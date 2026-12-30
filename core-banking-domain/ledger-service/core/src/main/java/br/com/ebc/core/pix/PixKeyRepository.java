// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.pix;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PixKeyRepository extends JpaRepository<PixKey, Long> {

    List<PixKey> findByClienteIdOrderByCriadaEmDesc(Long clienteId);

    List<PixKey> findByClienteIdAndStatusOrderByCriadaEmDesc(Long clienteId, String status);

    Optional<PixKey> findByClienteIdAndChaveId(Long clienteId, UUID chaveId);

    Optional<PixKey> findByValorAndStatus(String valor, String status);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select p from PixKey p where p.valor = :valor and p.status = :status")
    Optional<PixKey> findByValorAndStatusForUpdate(
            @Param("valor") String valor,
            @Param("status") String status);

    boolean existsByValorAndStatus(String valor, String status);

    long countByContaIdAndStatus(Long contaId, String status);
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.limite;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface LimitePixConfiguracaoRepository
        extends JpaRepository<LimitePixConfiguracao, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from LimitePixConfiguracao c where c.contaId = :contaId")
    Optional<LimitePixConfiguracao> findByIdForUpdate(@Param("contaId") Long contaId);
}

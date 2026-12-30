// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface LancamentoContabilRepository extends JpaRepository<LancamentoContabil, Long> {

    List<LancamentoContabil> findByTransacaoIdOrderById(Long transacaoId);

    List<LancamentoContabil> findByTransacaoIdInOrderByTransacaoIdAscIdAsc(
            List<Long> transacaoIds);

    boolean existsByTransacaoId(Long transacaoId);
}

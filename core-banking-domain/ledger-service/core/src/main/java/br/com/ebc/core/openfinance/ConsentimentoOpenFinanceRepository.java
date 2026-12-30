// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.openfinance;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.time.LocalDateTime;
import java.util.UUID;

public interface ConsentimentoOpenFinanceRepository extends JpaRepository<ConsentimentoOpenFinance, Long> {

    List<ConsentimentoOpenFinance> findByClienteIdOrderByDataSolicitacaoDesc(Long clienteId);

    boolean existsByClienteIdAndInstituicaoDestinoAndStatus(
            Long clienteId,
            String instituicaoDestino,
            String status);

    List<ConsentimentoOpenFinance> findByClienteIdAndStatusAndDataExpiracaoLessThanEqual(
            Long clienteId,
            String status,
            LocalDateTime agora);

    List<ConsentimentoOpenFinance> findByClienteIdAndInstituicaoDestinoAndStatusAndDataExpiracaoLessThanEqual(
            Long clienteId,
            String instituicaoDestino,
            String status,
            LocalDateTime agora);

    Optional<ConsentimentoOpenFinance> findByClienteIdAndConsentimentoId(Long clienteId, UUID consentimentoId);
}

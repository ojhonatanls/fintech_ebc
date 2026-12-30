// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.pix;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

public interface PixDevolucaoRepository extends JpaRepository<PixDevolucao, Long> {

    Optional<PixDevolucao> findByChaveIdempotencia(UUID chaveIdempotencia);

    Optional<PixDevolucao> findByRefundId(String refundId);

    @Query("select sum(d.valor) from PixDevolucao d "
            + "where d.transacaoOriginalId = :transacaoOriginalId "
            + "and d.status = 'CONCLUIDA'")
    BigDecimal totalConcluidoPorTransacaoOriginal(
            @Param("transacaoOriginalId") Long transacaoOriginalId);

    @Query("select coalesce(sum(d.valor), 0) from PixDevolucao d "
            + "where d.transacaoOriginalId = :transacaoOriginalId "
            + "and d.clienteId = :clienteId and d.status = 'CONCLUIDA'")
    BigDecimal totalConcluidoPorTransacaoOriginalECliente(
            @Param("transacaoOriginalId") Long transacaoOriginalId,
            @Param("clienteId") Long clienteId);

    Page<PixDevolucao> findByTransacaoOriginalIdAndClienteIdOrderByCriadoEmDescIdDesc(
            Long transacaoOriginalId,
            Long clienteId,
            Pageable pageable);

    @Modifying
    @Query(value = "INSERT INTO pix_devolucao "
            + "(refund_id, transacao_original_id, cliente_id, chave_idempotencia, "
            + "fingerprint, valor, motivo, status) "
            + "VALUES (:refundId, :transacaoOriginalId, :clienteId, :chaveIdempotencia, "
            + ":fingerprint, :valor, :motivo, 'PROCESSANDO') "
            + "ON CONFLICT DO NOTHING",
            nativeQuery = true)
    int tentarReservar(
            @Param("refundId") String refundId,
            @Param("transacaoOriginalId") Long transacaoOriginalId,
            @Param("clienteId") Long clienteId,
            @Param("chaveIdempotencia") UUID chaveIdempotencia,
            @Param("fingerprint") String fingerprint,
            @Param("valor") BigDecimal valor,
            @Param("motivo") String motivo);
}

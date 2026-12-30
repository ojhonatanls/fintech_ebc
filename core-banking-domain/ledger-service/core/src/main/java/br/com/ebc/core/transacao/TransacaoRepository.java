// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.transacao;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TransacaoRepository extends JpaRepository<Transacao, Long> {

    List<Transacao> findByContaOrigemIdOrContaDestinoId(Long origem, Long destino);

    @Query("select t from Transacao t "
            + "where t.contaOrigemId = :contaId or t.contaDestinoId = :contaId")
    Page<Transacao> buscarExtratoPorConta(
            @Param("contaId") Long contaId,
            Pageable pageable);

    @Query("select t from Transacao t "
            + "where (t.contaOrigemId = :contaId or t.contaDestinoId = :contaId) "
            + "and t.criadoEm >= :inicio and t.criadoEm < :fim "
            + "order by t.criadoEm desc")
    List<Transacao> buscarPorContaEPeriodo(
            @Param("contaId") Long contaId,
            @Param("inicio") LocalDateTime inicio,
            @Param("fim") LocalDateTime fim);

    @Query("select t from Transacao t "
            + "where t.tipo in :tipos and t.status = :status "
            + "and t.criadoEm >= :inicio and t.criadoEm < :fim "
            + "order by t.id")
    List<Transacao> buscarParaConciliacaoDiaria(
            @Param("tipos") List<String> tipos,
            @Param("status") String status,
            @Param("inicio") LocalDateTime inicio,
            @Param("fim") LocalDateTime fim);
    
    Transacao findByNossoNumero(String nossoNumero);

    Optional<Transacao> findByNossoNumeroAndTipoAndStatus(
            String nossoNumero,
            String tipo,
            String status);

    List<Transacao> findByIdIn(List<Long> ids);

    Optional<Transacao> findByParcelaId(Long parcelaId);

    List<Transacao> findByCartaoIdAndTipoStartingWithAndStatusAndCriadoEmGreaterThanEqualAndCriadoEmLessThan(
            Long cartaoId,
            String tipo,
            String status,
            LocalDateTime inicio,
            LocalDateTime fim);

    Optional<Transacao> findByChaveIdempotencia(UUID chaveIdempotencia);

    Page<Transacao> findByFaturaIdAndTipoAndStatusOrderByCriadoEmDescIdDesc(
            UUID faturaId,
            String tipo,
            String status,
            Pageable pageable);

    @Query("select coalesce(sum(t.valor), 0) from Transacao t "
            + "where t.faturaId = :faturaId "
            + "and t.tipo = :tipo and t.status = :status")
    BigDecimal somarPagamentosFatura(
            @Param("faturaId") UUID faturaId,
            @Param("tipo") String tipo,
            @Param("status") String status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Transacao t "
            + "where t.nossoNumero = :endToEndId "
            + "and t.tipo = 'PIX' and t.status = 'CONCLUIDA'")
    Optional<Transacao> buscarPixConcluidoParaDevolucao(
            @Param("endToEndId") String endToEndId);
}

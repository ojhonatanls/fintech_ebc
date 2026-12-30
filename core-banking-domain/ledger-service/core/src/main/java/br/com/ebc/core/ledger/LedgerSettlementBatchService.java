// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@Service
public class LedgerSettlementBatchService {

    private static final ZoneId FUSO_LEDGER = ZoneId.of("America/Sao_Paulo");
    private static final List<String> TIPOS_CONCILIAVEIS = List.of(
            "PIX",
            "TRANSFERENCIA",
            "COMPRA_CARTAO_CREDITO",
            "COMPRA_CARTAO_DEBITO");
    private static final DateTimeFormatter SUFIXO_LOTE = DateTimeFormatter.BASIC_ISO_DATE;

    private final TransacaoRepository transacaoRepository;
    private final LancamentoContabilRepository lancamentoRepository;
    private final LedgerSettlementBatchRepository batchRepository;
    private final LedgerSettlementBatchItemRepository itemRepository;
    private final LedgerSettlementEventPublisher eventPublisher;
    private Clock clock = Clock.system(FUSO_LEDGER);

    public LedgerSettlementBatchService(
            TransacaoRepository transacaoRepository,
            LancamentoContabilRepository lancamentoRepository,
            LedgerSettlementBatchRepository batchRepository,
            LedgerSettlementBatchItemRepository itemRepository,
            LedgerSettlementEventPublisher eventPublisher) {
        this.transacaoRepository = transacaoRepository;
        this.lancamentoRepository = lancamentoRepository;
        this.batchRepository = batchRepository;
        this.itemRepository = itemRepository;
        this.eventPublisher = eventPublisher;
    }

    @Scheduled(cron = "0 10 0 * * *", zone = "America/Sao_Paulo")
    @Transactional
    public void publicarLoteDoDiaAnterior() {
        processarData(LocalDate.now(clock).minusDays(1));
    }

    @Transactional
    public Optional<LedgerSettlementBatch> processarData(LocalDate dataReferencia) {
        Objects.requireNonNull(dataReferencia, "A data de referência é obrigatória.");
        Optional<LedgerSettlementBatch> existente =
                batchRepository.findByReferenceDate(dataReferencia);
        if (existente.isPresent()) {
            return existente;
        }

        LocalDateTime inicio = dataReferencia.atStartOfDay();
        LocalDateTime fim = inicio.plusDays(1);
        List<Transacao> transacoes = transacaoRepository.buscarParaConciliacaoDiaria(
                TIPOS_CONCILIAVEIS,
                "CONCLUIDA",
                inicio,
                fim);
        if (transacoes.isEmpty()) {
            return Optional.empty();
        }
        validarLancamentosContabeis(transacoes);

        List<LedgerSettlementEventPublisher.SettlementEntry> lancamentos =
                new ArrayList<>(transacoes.size());
        for (Transacao transacao : transacoes) {
            lancamentos.add(LedgerSettlementEventPublisher.SettlementEntry.fromTransaction(
                    transacao,
                    modalidade(transacao)));
        }

        String batchId = "EBC-SETTLE-" + dataReferencia.format(SUFIXO_LOTE);
        LedgerSettlementEventPublisher.SettlementBatch lote =
                eventPublisher.prepareBatch(batchId, dataReferencia, lancamentos);
        OutboxEvent evento = eventPublisher.publishBatch(lote);
        if (evento == null || evento.getId() == null) {
            throw new IllegalStateException(
                    "O evento da liquidação diária não foi persistido na outbox.");
        }

        LedgerSettlementBatch registro = new LedgerSettlementBatch();
        registro.setBatchId(lote.batchId());
        registro.setReferenceDate(lote.referenceDate());
        registro.setTransactionCount(lote.transactionCount());
        registro.setSettledVolume(lote.settledVolume());
        registro.setSourceDigest(lote.sourceDigest());
        registro.setOutboxEventId(evento.getId());
        registro.setStatus(LedgerSettlementBatch.ENFILEIRADO);
        registro.setCreatedAt(LocalDateTime.now(clock));
        LedgerSettlementBatch salvo = batchRepository.save(registro);
        if (salvo.getId() == null) {
            throw new IllegalStateException(
                    "O lote persistido precisa possuir identificador interno.");
        }
        List<LedgerSettlementBatchItem> itens = new ArrayList<>(transacoes.size());
        for (LedgerSettlementEventPublisher.SettlementEntry lancamento : lancamentos) {
            LedgerSettlementBatchItem item = new LedgerSettlementBatchItem();
            item.setBatchId(salvo.getId());
            item.setTransacaoId(Long.valueOf(lancamento.transactionId()));
            item.setRail(lancamento.rail());
            item.setAmount(lancamento.amount());
            item.setSettledAt(lancamento.settledAt());
            item.setRiskAssessmentDigest(lancamento.riskAssessmentDigest());
            item.setStatus(LedgerSettlementBatchItem.INCLUSO);
            itens.add(item);
        }
        itemRepository.saveAll(itens);
        return Optional.of(salvo);
    }

    void setClock(Clock clock) {
        this.clock = Objects.requireNonNull(clock);
    }

    private String modalidade(Transacao transacao) {
        if ("PIX".equals(transacao.getTipo())) {
            return "PIX";
        }
        if ("TRANSFERENCIA".equals(transacao.getTipo())) {
            return "TED";
        }
        if ("COMPRA_CARTAO_CREDITO".equals(transacao.getTipo())
                || "COMPRA_CARTAO_DEBITO".equals(transacao.getTipo())) {
            return "CARD";
        }
        throw new IllegalArgumentException(
                "A modalidade da transação não pode ser conciliada.");
    }

    private void validarLancamentosContabeis(List<Transacao> transacoes) {
        List<Long> transacaoIds = transacoes.stream()
                .map(Transacao::getId)
                .toList();
        List<LancamentoContabil> lancamentos =
                lancamentoRepository.findByTransacaoIdInOrderByTransacaoIdAscIdAsc(
                        transacaoIds);
        Map<Long, List<LancamentoContabil>> porTransacao = new HashMap<>();
        for (LancamentoContabil lancamento : lancamentos) {
            porTransacao.computeIfAbsent(
                    lancamento.getTransacaoId(),
                    ignorado -> new ArrayList<>()).add(lancamento);
        }
        for (Transacao transacao : transacoes) {
            List<LancamentoContabil> lancamentosDaTransacao = porTransacao.getOrDefault(
                    transacao.getId(),
                    List.of());
            if (!possuiLancamentosEquilibrados(transacao, lancamentosDaTransacao)) {
                throw new IllegalStateException(
                        "A transação concluída não possui lançamentos contábeis equilibrados: "
                                + transacao.getId());
            }
        }
    }

    private boolean possuiLancamentosEquilibrados(
            Transacao transacao,
            List<LancamentoContabil> lancamentos) {
        if (transacao.getValor() == null || lancamentos.size() != 2) {
            return false;
        }
        BigDecimal totalDebitos = BigDecimal.ZERO;
        BigDecimal totalCreditos = BigDecimal.ZERO;
        LancamentoContabil debito = null;
        LancamentoContabil credito = null;
        for (LancamentoContabil lancamento : lancamentos) {
            if (lancamento.getValor() == null) {
                return false;
            }
            if ("DEBITO".equals(lancamento.getLado())) {
                totalDebitos = totalDebitos.add(lancamento.getValor());
                if (debito != null) {
                    return false;
                }
                debito = lancamento;
            } else if ("CREDITO".equals(lancamento.getLado())) {
                totalCreditos = totalCreditos.add(lancamento.getValor());
                if (credito != null) {
                    return false;
                }
                credito = lancamento;
            } else {
                return false;
            }
        }
        if (debito == null || credito == null
                || totalDebitos.compareTo(transacao.getValor()) != 0
                || totalCreditos.compareTo(transacao.getValor()) != 0
                || debito.getValor().compareTo(transacao.getValor()) != 0
                || credito.getValor().compareTo(transacao.getValor()) != 0) {
            return false;
        }
        if ("COMPRA_CARTAO_CREDITO".equals(transacao.getTipo())) {
            return transacao.getCartaoId() != null
                    && transacao.getContaOrigemId() != null
                    && debito.getContaId() == null
                    && credito.getContaId() == null
                    && debito.getContaContabil() != null
                    && !debito.getContaContabil().isBlank()
                    && credito.getContaContabil() != null
                    && !credito.getContaContabil().isBlank()
                    && !debito.getContaContabil().equals(credito.getContaContabil());
        }
        if ("COMPRA_CARTAO_DEBITO".equals(transacao.getTipo())) {
            return transacao.getCartaoId() != null
                    && transacao.getContaOrigemId() != null
                    && transacao.getContaOrigemId().equals(debito.getContaId())
                    && debito.getContaContabil() == null
                    && credito.getContaId() == null
                    && credito.getContaContabil() != null
                    && !credito.getContaContabil().isBlank();
        }
        return transacao.getContaOrigemId() != null
                && transacao.getContaDestinoId() != null
                && transacao.getContaOrigemId().equals(debito.getContaId())
                && debito.getContaContabil() == null
                && transacao.getContaDestinoId().equals(credito.getContaId())
                && credito.getContaContabil() == null;
    }
}

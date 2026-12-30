// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.cartao;

import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import br.com.ebc.core.ledger.LancamentoContabil;
import br.com.ebc.core.ledger.LancamentoContabilRepository;
import br.com.ebc.core.ledger.LancamentoContabilService;
import br.com.ebc.core.ledger.OutboxEventService;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import br.com.ebc.credit.fatura.FaturaService;
import br.com.ebc.credit.fatura.InvoiceClosingCalculatorService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class FaturaCartaoService {

    private static final String TIPO_COMPRA_CREDITO = "COMPRA_CARTAO_CREDITO";
    private static final String TIPO_PAGAMENTO_FATURA_CARTAO = "PAGAMENTO_FATURA_CARTAO";
    private static final String CONTA_PAGAMENTO_FATURA_CARTAO =
            "PAGAMENTOS_FATURA_CARTAO_A_RECEBER";
    private static final String STATUS_TRANSACAO_CONCLUIDA = "CONCLUIDA";

    private final FaturaCartaoRepository faturaRepository;
    private final FaturaCartaoItemRepository itemRepository;
    private final CartaoRepository cartaoRepository;
    private final ClienteRepository clienteRepository;
    private final ContaRepository contaRepository;
    private final TransacaoRepository transacaoRepository;
    private final FaturaService calculadoraFatura;
    private final LancamentoContabilService lancamentoContabilService;
    private final LancamentoContabilRepository lancamentoRepository;
    private final OutboxEventService outboxEventService;
    private final InvoiceClosingCalculatorService calculadoraFechamento;

    public FaturaCartaoService(
            FaturaCartaoRepository faturaRepository,
            FaturaCartaoItemRepository itemRepository,
            CartaoRepository cartaoRepository,
            ClienteRepository clienteRepository,
            ContaRepository contaRepository,
            TransacaoRepository transacaoRepository,
            FaturaService calculadoraFatura,
            LancamentoContabilService lancamentoContabilService,
            LancamentoContabilRepository lancamentoRepository,
            OutboxEventService outboxEventService,
            InvoiceClosingCalculatorService calculadoraFechamento) {
        this.faturaRepository = faturaRepository;
        this.itemRepository = itemRepository;
        this.cartaoRepository = cartaoRepository;
        this.clienteRepository = clienteRepository;
        this.contaRepository = contaRepository;
        this.transacaoRepository = transacaoRepository;
        this.calculadoraFatura = calculadoraFatura;
        this.lancamentoContabilService = lancamentoContabilService;
        this.lancamentoRepository = lancamentoRepository;
        this.outboxEventService = outboxEventService;
        this.calculadoraFechamento = calculadoraFechamento;
    }

    @Transactional
    public FaturaCartaoDetalhe fecharFatura(
            String email, Long cartaoId, FaturaFechamentoRequest request) {
        Cliente titular = localizarTitular(email);
        Cartao cartao = cartaoRepository.findByIdAndClienteIdForUpdate(cartaoId, titular.getId())
                .orElseThrow(() -> new BusinessException("Cartao nao encontrado para este titular"));
        validarPeriodo(request);
        if (!"CREDITO".equals(cartao.getTipo())) {
            throw new BusinessException("Somente cartao de credito possui fatura");
        }

        return faturaRepository.findByCartaoIdAndPeriodoInicioAndPeriodoFim(
                        cartaoId, request.periodoInicio(), request.periodoFim())
                .map(this::detalhar)
                .orElseGet(() -> criarFatura(cartao, request));
    }

    @Transactional(readOnly = true)
    public List<FaturaCartao> listarFaturas(String email, Long cartaoId) {
        Cliente titular = localizarTitular(email);
        cartaoRepository.findByIdAndClienteId(cartaoId, titular.getId())
                .orElseThrow(() -> new BusinessException("Cartao nao encontrado para este titular"));
        return faturaRepository.findByCartaoIdOrderByPeriodoFimDesc(cartaoId);
    }

    @Transactional(readOnly = true)
    public FaturaCartaoDetalhe consultarFatura(String email, UUID faturaId) {
        Cliente titular = localizarTitular(email);
        FaturaCartao fatura = faturaRepository.findByFaturaId(faturaId)
                .orElseThrow(() -> new BusinessException("Fatura nao encontrada"));
        cartaoRepository.findByIdAndClienteId(fatura.getCartaoId(), titular.getId())
                .orElseThrow(() -> new BusinessException("Fatura nao encontrada"));
        return detalhar(fatura);
    }

    @Transactional
    public PagamentoFaturaResponse pagarFatura(
            String email, UUID faturaId, PagamentoFaturaRequest request) {
        Cliente titular = localizarTitular(email);
        FaturaCartao referenciaFatura = faturaRepository.findByFaturaId(faturaId)
                .orElseThrow(() -> new BusinessException("Fatura nao encontrada"));
        Cartao cartao = cartaoRepository.findByIdAndClienteIdForUpdate(
                        referenciaFatura.getCartaoId(), titular.getId())
                .orElseThrow(() -> new BusinessException("Fatura nao encontrada"));
        FaturaCartao fatura = faturaRepository.findByFaturaIdForUpdate(faturaId)
                .orElseThrow(() -> new BusinessException("Fatura nao encontrada"));
        if (!cartao.getId().equals(fatura.getCartaoId())) {
            throw new BusinessException("Fatura nao encontrada");
        }

        validarPagamento(request);
        Transacao pagamentoExistente = transacaoRepository
                .findByChaveIdempotencia(request.chaveIdempotencia())
                .orElse(null);
        if (pagamentoExistente != null) {
            if (!faturaId.equals(pagamentoExistente.getFaturaId())
                    || pagamentoExistente.getValor().compareTo(request.valor()) != 0) {
                throw new BusinessException("Chave de idempotencia ja utilizada em outro pagamento");
            }
            return respostaPagamento(fatura, pagamentoExistente, true);
        }
        if (FaturaCartao.STATUS_CONSOLIDADA.equals(fatura.getStatus())) {
            throw new BusinessException("Fatura consolidada em outra fatura");
        }

        BigDecimal saldoDevedor = calculadoraFatura.calculateRemainingBalance(
                fatura.getValorTotal(), fatura.getValorPago());
        if (saldoDevedor.signum() == 0) {
            throw new BusinessException("Fatura ja esta paga");
        }
        if (request.valor().compareTo(saldoDevedor) > 0) {
            throw new BusinessException("Pagamento excede o saldo devedor da fatura");
        }
        if (cartao.getSaldoDevedor() == null || cartao.getSaldoDevedor().compareTo(request.valor()) < 0) {
            throw new BusinessException("Saldo devedor do cartao inconsistente com a fatura");
        }

        Conta conta = contaRepository.findByIdForUpdate(cartao.getContaId())
                .orElseThrow(() -> new BusinessException("Conta de pagamento nao encontrada"));
        if (!titular.getId().equals(conta.getClienteId()) || !"ATIVA".equals(conta.getStatus())) {
            throw new BusinessException("Conta de pagamento nao esta disponivel");
        }
        if (conta.getSaldo().compareTo(request.valor()) < 0) {
            throw new BusinessException("Saldo insuficiente para pagar a fatura");
        }

        LocalDateTime processadoEm = LocalDateTime.now();
        conta.setSaldo(conta.getSaldo().subtract(request.valor()).setScale(2, RoundingMode.UNNECESSARY));
        cartao.setSaldoDevedor(cartao.getSaldoDevedor().subtract(request.valor()));
        fatura.setValorPago(fatura.getValorPago().add(request.valor()));

        BigDecimal saldoFatura = calculadoraFatura.calculateRemainingBalance(
                fatura.getValorTotal(), fatura.getValorPago());
        if (saldoFatura.signum() == 0) {
            fatura.setStatus(FaturaCartao.STATUS_PAGA);
            fatura.setPagaEm(processadoEm);
        } else {
            fatura.setStatus(FaturaCartao.STATUS_PARCIAL);
        }

        contaRepository.save(conta);
        cartaoRepository.save(cartao);
        faturaRepository.save(fatura);

        Transacao transacao = new Transacao();
        transacao.setContaOrigemId(conta.getId());
        transacao.setCartaoId(cartao.getId());
        transacao.setFaturaId(faturaId);
        transacao.setChaveIdempotencia(request.chaveIdempotencia());
        transacao.setValor(request.valor());
        transacao.setTipo(TIPO_PAGAMENTO_FATURA_CARTAO);
        transacao.setStatus(STATUS_TRANSACAO_CONCLUIDA);
        transacao.setDescricao("Pagamento da fatura do cartao final " + cartao.getNumero().substring(
                Math.max(0, cartao.getNumero().length() - 4)));
        transacao.setCriadoEm(processadoEm);
        Transacao salva = transacaoRepository.save(transacao);
        lancamentoContabilService.registrarMovimentoExterno(
                salva, conta, request.valor(), "DEBITO", CONTA_PAGAMENTO_FATURA_CARTAO);
        outboxEventService.enfileirarTransacao("FATURA_CARTAO_PAGA", salva);

        return respostaPagamento(fatura, salva, false);
    }

    @Transactional(readOnly = true)
    public FaturaCartaoPagamentoHistorico consultarPagamentos(
            String email, UUID faturaId, int pagina, int tamanhoPagina) {
        if (pagina < 0 || tamanhoPagina < 1 || tamanhoPagina > 100) {
            throw new BusinessException("Paginacao de pagamentos invalida");
        }
        Cliente titular = localizarTitular(email);
        FaturaCartao fatura = faturaRepository.findByFaturaId(faturaId)
                .orElseThrow(() -> new BusinessException("Fatura nao encontrada"));
        cartaoRepository.findByIdAndClienteId(fatura.getCartaoId(), titular.getId())
                .orElseThrow(() -> new BusinessException("Fatura nao encontrada"));

        Page<Transacao> transacoes = transacaoRepository
                .findByFaturaIdAndTipoAndStatusOrderByCriadoEmDescIdDesc(
                        faturaId,
                        TIPO_PAGAMENTO_FATURA_CARTAO,
                        STATUS_TRANSACAO_CONCLUIDA,
                        PageRequest.of(pagina, tamanhoPagina));
        List<Long> transacaoIds = transacoes.getContent().stream()
                .map(Transacao::getId)
                .toList();
        List<LancamentoContabil> lancamentos = transacaoIds.isEmpty()
                ? List.of()
                : lancamentoRepository.findByTransacaoIdInOrderByTransacaoIdAscIdAsc(
                        transacaoIds);
        Map<Long, List<LancamentoContabil>> lancamentosPorTransacao =
                lancamentos.stream().collect(Collectors.groupingBy(
                        LancamentoContabil::getTransacaoId));
        List<FaturaCartaoPagamentoHistorico.Pagamento> pagamentos =
                transacoes.getContent().stream()
                        .map(transacao -> new FaturaCartaoPagamentoHistorico.Pagamento(
                                transacao.getId(),
                                transacao.getValor(),
                                transacao.getCriadoEm(),
                                lancamentosConciliados(
                                        transacao,
                                        lancamentosPorTransacao.getOrDefault(
                                                transacao.getId(),
                                                List.of()))))
                        .toList();
        BigDecimal valorPagamentos = transacaoRepository.somarPagamentosFatura(
                faturaId,
                TIPO_PAGAMENTO_FATURA_CARTAO,
                STATUS_TRANSACAO_CONCLUIDA);
        if (valorPagamentos == null) {
            valorPagamentos = BigDecimal.ZERO.setScale(2);
        }

        return new FaturaCartaoPagamentoHistorico(
                faturaId,
                fatura.getValorTotal(),
                fatura.getValorPago(),
                calculadoraFatura.calculateRemainingBalance(
                        fatura.getValorTotal(),
                        fatura.getValorPago()),
                valorPagamentos,
                valorPagamentos.compareTo(fatura.getValorPago()) == 0,
                transacoes.getTotalElements(),
                pagina,
                tamanhoPagina,
                pagamentos);
    }

    private boolean lancamentosConciliados(
            Transacao transacao, List<LancamentoContabil> lancamentos) {
        if (transacao.getId() == null
                || transacao.getValor() == null
                || transacao.getContaOrigemId() == null
                || lancamentos.size() != 2) {
            return false;
        }
        boolean debitoConta = false;
        boolean creditoContabil = false;
        for (LancamentoContabil lancamento : lancamentos) {
            if (!transacao.getId().equals(lancamento.getTransacaoId())
                    || lancamento.getValor() == null
                    || lancamento.getValor().compareTo(transacao.getValor()) != 0) {
                return false;
            }
            if ("DEBITO".equals(lancamento.getLado())
                    && transacao.getContaOrigemId().equals(lancamento.getContaId())
                    && lancamento.getContaContabil() == null) {
                debitoConta = true;
            } else if ("CREDITO".equals(lancamento.getLado())
                    && lancamento.getContaId() == null
                    && CONTA_PAGAMENTO_FATURA_CARTAO.equals(lancamento.getContaContabil())) {
                creditoContabil = true;
            }
        }
        return debitoConta && creditoContabil;
    }

    private FaturaCartaoDetalhe criarFatura(Cartao cartao, FaturaFechamentoRequest request) {
        LocalDateTime inicio = request.periodoInicio().atStartOfDay();
        LocalDateTime fimExclusivo = request.periodoFim().plusDays(1).atStartOfDay();
        List<Transacao> compras = transacaoRepository
                .findByCartaoIdAndTipoStartingWithAndStatusAndCriadoEmGreaterThanEqualAndCriadoEmLessThan(
                        cartao.getId(), TIPO_COMPRA_CREDITO, STATUS_TRANSACAO_CONCLUIDA, inicio, fimExclusivo);
        BigDecimal comprasPeriodo = compras.stream()
                .map(Transacao::getValor)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        List<FaturaCartao> faturasAnteriores = faturasAnteriores(cartao.getId());
        BigDecimal saldoAnterior = saldoAnterior(faturasAnteriores);
        InvoiceClosingCalculatorService.InvoiceClosing fechamento =
                calculadoraFechamento.calculate(
                        new InvoiceClosingCalculatorService.InvoiceInput(
                                comprasPeriodo,
                                saldoAnterior,
                                BigDecimal.ZERO,
                                new BigDecimal("0.10")));
        BigDecimal total = fechamento.totalDue();

        FaturaCartao fatura = new FaturaCartao();
        fatura.setFaturaId(UUID.randomUUID());
        fatura.setCartaoId(cartao.getId());
        fatura.setPeriodoInicio(request.periodoInicio());
        fatura.setPeriodoFim(request.periodoFim());
        fatura.setDataVencimento(request.dataVencimento());
        fatura.setValorTotal(total);
        fatura.setValorPago(BigDecimal.ZERO.setScale(2));
        fatura.setStatus(total.signum() == 0 ? FaturaCartao.STATUS_PAGA : FaturaCartao.STATUS_ABERTA);
        fatura.setPagamentoMinimo(fechamento.minimumDue());
        fatura.setSaldoRotativo(fechamento.revolvingBalance());
        fatura.setJurosRotativo(fechamento.revolvingInterest());
        fatura.setSaldoProximaFatura(fechamento.nextInvoiceBalance());
        fatura.setFechadaEm(LocalDateTime.now());
        if (total.signum() == 0) {
            fatura.setPagaEm(fatura.getFechadaEm());
        }
        FaturaCartao salva = faturaRepository.save(fatura);
        for (FaturaCartao faturaAnterior : faturasAnteriores) {
            BigDecimal saldoFaturaAnterior = calculadoraFatura.calculateRemainingBalance(
                    faturaAnterior.getValorTotal(), faturaAnterior.getValorPago());
            if (saldoFaturaAnterior.signum() > 0) {
                faturaAnterior.setStatus(FaturaCartao.STATUS_CONSOLIDADA);
                faturaRepository.save(faturaAnterior);
            }
        }

        cartao.setSaldoDevedor(fechamento.nextInvoiceBalance());
        cartaoRepository.save(cartao);

        List<FaturaCartaoItem> itens = new ArrayList<>();
        for (Transacao compra : compras) {
            FaturaCartaoItem item = new FaturaCartaoItem();
            item.setFaturaId(salva.getId());
            item.setTransacaoId(compra.getId());
            item.setDescricao(compra.getDescricao() == null ? "Compra no cartao" : compra.getDescricao());
            item.setValor(compra.getValor());
            item.setCompraEm(compra.getCriadoEm());
            itens.add(item);
        }
        if (!itens.isEmpty()) {
            itemRepository.saveAll(itens);
        }
        return new FaturaCartaoDetalhe(salva, itens);
    }

    private List<FaturaCartao> faturasAnteriores(Long cartaoId) {
        return faturaRepository.findByCartaoIdAndStatusInOrderByPeriodoFimDesc(
                cartaoId, List.of(FaturaCartao.STATUS_ABERTA, FaturaCartao.STATUS_PARCIAL));
    }

    private BigDecimal saldoAnterior(List<FaturaCartao> faturas) {
        return faturas.stream()
                .map(fatura -> calculadoraFatura.calculateRemainingBalance(
                        fatura.getValorTotal(), fatura.getValorPago()))
                .reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add)
                .setScale(2, RoundingMode.UNNECESSARY);
    }

    private FaturaCartaoDetalhe detalhar(FaturaCartao fatura) {
        return new FaturaCartaoDetalhe(
                fatura, itemRepository.findByFaturaIdOrderByCompraEmAsc(fatura.getId()));
    }

    private PagamentoFaturaResponse respostaPagamento(
            FaturaCartao fatura, Transacao transacao, boolean jaProcessado) {
        return new PagamentoFaturaResponse(
                fatura.getFaturaId(),
                transacao.getId(),
                transacao.getValor(),
                calculadoraFatura.calculateRemainingBalance(fatura.getValorTotal(), fatura.getValorPago()),
                fatura.getStatus(),
                transacao.getCriadoEm(),
                jaProcessado);
    }

    private Cliente localizarTitular(String email) {
        if (email == null || email.isBlank()) {
            throw new BusinessException("Titular autenticado nao identificado");
        }
        List<Cliente> clientes = clienteRepository.findByEmailIgnoreCase(email.trim());
        if (clientes.size() != 1) {
            throw new BusinessException("Cadastro do titular nao encontrado");
        }
        return clientes.get(0);
    }

    private void validarPeriodo(FaturaFechamentoRequest request) {
        if (request == null || request.periodoInicio() == null || request.periodoFim() == null
                || request.dataVencimento() == null) {
            throw new BusinessException("Periodo e vencimento da fatura sao obrigatorios");
        }
        long diasPeriodo = ChronoUnit.DAYS.between(request.periodoInicio(), request.periodoFim());
        if (diasPeriodo < 0 || diasPeriodo > 30 || request.periodoFim().isAfter(LocalDate.now())
                || !request.dataVencimento().isAfter(request.periodoFim())) {
            throw new BusinessException("Periodo ou vencimento da fatura invalido");
        }
    }

    private void validarPagamento(PagamentoFaturaRequest request) {
        if (request == null || request.valor() == null || request.chaveIdempotencia() == null
                || request.valor().signum() <= 0
                || request.valor().stripTrailingZeros().scale() > 2) {
            throw new BusinessException("Valor e chave de idempotencia sao obrigatorios");
        }
    }
}

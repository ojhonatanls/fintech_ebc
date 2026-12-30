// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.emprestimo;

import br.com.ebc.core.cliente.Cliente;
import br.com.ebc.core.cliente.ClienteRepository;
import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import br.com.ebc.core.dto.EmprestimoRequest;
import br.com.ebc.core.ledger.LancamentoContabilService;
import br.com.ebc.core.ledger.OutboxEventService;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import br.com.ebc.core.util.DateUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Serviço de Concessão de Empréstimos Pessoais.
 * Implementa tabela Price, análise de score simulada e gestão de parcelas.
 */
@Service
public class EmprestimoService {

    @Autowired
    private EmprestimoRepository emprestimoRepository;

    @Autowired
    private ParcelaRepository parcelaRepository;

    @Autowired
    private ContaRepository contaRepository;

    @Autowired
    private ClienteRepository clienteRepository;

    @Autowired
    private TransacaoRepository transacaoRepository;

    @Autowired
    private LancamentoContabilService lancamentoContabilService;

    @Autowired
    private OutboxEventService outboxEventService;

    public List<Parcela> listarParcelas(Long emprestimoId, String email) {
        Cliente titular = localizarTitular(email);
        emprestimoRepository.findByIdAndClienteId(emprestimoId, titular.getId())
                .orElseThrow(() -> new BusinessException("Emprestimo nao encontrado"));
        return parcelaRepository.findByEmprestimoIdOrderByNumeroParcela(emprestimoId);
    }

    @Transactional(readOnly = true)
    public List<Emprestimo> listarPorClienteAutenticado(Long clienteId, String email) {
        Cliente titular = localizarTitular(email);
        if (!titular.getId().equals(clienteId)) {
            throw new BusinessException("Emprestimos nao encontrados para este titular");
        }
        return emprestimoRepository.findByClienteId(titular.getId());
    }

    @Transactional
    public PagamentoParcelaResponse pagarParcela(Long emprestimoId, Long parcelaId, String email) {
        Cliente titular = localizarTitular(email);
        Emprestimo emprestimo = emprestimoRepository
                .findByIdAndClienteIdForUpdate(emprestimoId, titular.getId())
                .orElseThrow(() -> new BusinessException("Emprestimo nao encontrado"));

        Parcela parcela = parcelaRepository.findByIdAndEmprestimoIdForUpdate(parcelaId, emprestimoId)
                .orElseThrow(() -> new BusinessException("Parcela nao encontrada para este emprestimo"));
        if ("PAGO".equals(parcela.getStatus())) {
            Transacao transacaoExistente = transacaoRepository.findByParcelaId(parcelaId)
                    .orElseThrow(() -> new BusinessException("Pagamento da parcela sem transacao vinculada"));
            return respostaPagamento(parcela, transacaoExistente, true);
        }
        if (!"PENDENTE".equals(parcela.getStatus()) && !"ATRASADO".equals(parcela.getStatus())) {
            throw new BusinessException("Parcela nao pode ser paga no status atual");
        }
        if (!"APROVADO".equals(emprestimo.getStatus())) {
            throw new BusinessException("Emprestimo nao esta ativo para pagamento");
        }

        Conta conta = contaRepository.findByIdForUpdate(emprestimo.getContaId())
                .orElseThrow(() -> new BusinessException("Conta vinculada ao emprestimo nao encontrada"));
        if (!titular.getId().equals(conta.getClienteId()) || !"ATIVA".equals(conta.getStatus())) {
            throw new BusinessException("Conta do emprestimo nao esta disponivel");
        }

        if (conta.getSaldo() == null || conta.getSaldo().signum() < 0) {
            throw new BusinessException("Saldo da conta indisponivel para pagamento");
        }
        BigDecimal saldo;
        try {
            saldo = conta.getSaldo().setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw new BusinessException("Saldo da conta possui precisao monetaria invalida");
        }
        BigDecimal valorParcela = parcela.getValor();
        if (valorParcela == null || valorParcela.signum() <= 0) {
            throw new BusinessException("Valor da parcela invalido");
        }
        if (saldo.compareTo(valorParcela) < 0) {
            throw new BusinessException("Saldo insuficiente para pagar a parcela");
        }

        LocalDateTime processadoEm = LocalDateTime.now();
        conta.setSaldo(saldo.subtract(valorParcela).setScale(2, RoundingMode.UNNECESSARY));
        contaRepository.save(conta);

        parcela.setStatus("PAGO");
        parcela.setDataPagamento(processadoEm);
        parcelaRepository.save(parcela);

        Transacao transacao = new Transacao();
        transacao.setContaOrigemId(conta.getId());
        transacao.setValor(valorParcela);
        transacao.setTipo("PAGAMENTO_PARCELA");
        transacao.setStatus("CONCLUIDA");
        transacao.setDescricao("Pagamento da parcela " + parcela.getNumeroParcela()
                + " do emprestimo " + emprestimoId);
        transacao.setEmprestimoId(emprestimoId);
        transacao.setParcelaId(parcelaId);
        transacao.setCriadoEm(processadoEm);
        Transacao salva = transacaoRepository.save(transacao);
        lancamentoContabilService.registrarMovimentoExterno(
                salva, conta, valorParcela, "DEBITO", "CARTEIRA_EMPRESTIMO_A_RECEBER");
        outboxEventService.enfileirarTransacao("PARCELA_EMPRESTIMO_PAGA", salva);

        long parcelasEmAberto = parcelaRepository.countByEmprestimoIdAndStatusIn(
                emprestimoId, List.of("PENDENTE", "ATRASADO"));
        if (parcelasEmAberto == 0) {
            emprestimo.setStatus("QUITADO");
            emprestimoRepository.save(emprestimo);
        }

        return respostaPagamento(parcela, salva, false);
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

    private PagamentoParcelaResponse respostaPagamento(
            Parcela parcela, Transacao transacao, boolean jaProcessado) {
        return new PagamentoParcelaResponse(
                parcela.getId(),
                transacao.getId(),
                transacao.getValor(),
                transacao.getStatus(),
                transacao.getCriadoEm(),
                jaProcessado);
    }

    @Transactional
    public Emprestimo solicitar(EmprestimoRequest request, String email) {
        if (request == null || request.getContaId() == null || request.getValor() == null
                || request.getParcelas() == null || request.getValor().signum() <= 0
                || request.getParcelas() <= 0) {
            throw new BusinessException("Dados do emprestimo invalidos");
        }
        Cliente titular = localizarTitular(email);
        BigDecimal valorPedido;
        try {
            valorPedido = request.getValor().setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw new BusinessException("Valor do emprestimo deve ter no maximo duas casas decimais");
        }
        Conta contaCredito = contaRepository.findByIdForUpdate(request.getContaId())
                .orElseThrow(() -> new BusinessException("Conta do emprestimo nao encontrada"));
        if (!titular.getId().equals(contaCredito.getClienteId())) {
            throw new BusinessException("Conta do emprestimo nao pertence ao titular autenticado");
        }
        if (!"ATIVA".equals(contaCredito.getStatus())) {
            throw new BusinessException("Conta do emprestimo nao esta ativa");
        }
        if (contaCredito.getSaldo() == null || contaCredito.getSaldo().signum() < 0) {
            throw new BusinessException("Saldo da conta indisponivel para liberacao do emprestimo");
        }

        Emprestimo emp = new Emprestimo();
        emp.setClienteId(contaCredito.getClienteId());
        emp.setContaId(request.getContaId());
        emp.setValorSolicitado(valorPedido);
        emp.setParcelas(request.getParcelas());
        emp.setStatus("ANALISE");
        emp.setDataSolicitacao(DateUtil.now());

        // Simulação de Score de Crédito Interno
        double score = Math.random(); 
        BigDecimal taxaJuros;

        if (score > 0.8) {
            taxaJuros = new BigDecimal("0.015"); // 1.5% a.m para bons pagadores
            emp.setStatus("APROVADO");
        } else if (score > 0.5) {
            taxaJuros = new BigDecimal("0.035"); // 3.5% a.m risco médio
            emp.setStatus("APROVADO");
        } else {
            emp.setStatus("REJEITADO");
            taxaJuros = BigDecimal.ZERO;
        }

        if ("APROVADO".equals(emp.getStatus())) {
            emp.setDataAprovacao(DateUtil.now());
            emp.setValorAprovado(valorPedido);
            emp.setTaxaJuros(taxaJuros);

            Emprestimo salvo = emprestimoRepository.save(emp);
            gerarParcelasPrice(salvo, valorPedido, request.getParcelas(), taxaJuros);

            contaCredito.setSaldo(
                    contaCredito.getSaldo().add(valorPedido).setScale(2, RoundingMode.UNNECESSARY));
            contaRepository.save(contaCredito);

            Transacao liberacao = new Transacao();
            liberacao.setContaDestinoId(contaCredito.getId());
            liberacao.setEmprestimoId(salvo.getId());
            liberacao.setValor(valorPedido);
            liberacao.setTipo("LIBERACAO_EMPRESTIMO");
            liberacao.setStatus("CONCLUIDA");
            liberacao.setDescricao("Liberacao do emprestimo " + salvo.getId());
            liberacao.setCriadoEm(LocalDateTime.now());
            Transacao transacaoSalva = transacaoRepository.save(liberacao);
            lancamentoContabilService.registrarMovimentoExterno(
                    transacaoSalva, contaCredito, valorPedido, "CREDITO", "CARTEIRA_EMPRESTIMO_A_RECEBER");
            outboxEventService.enfileirarTransacao("EMPRESTIMO_LIBERADO", transacaoSalva);
            return salvo;
        }

        return emprestimoRepository.save(emp);
    }

    /**
     * Gera parcelas usando o Sistema de Amortização Price (parcelas fixas).
     * Fórmula: PMT = PV * [ i(1+i)^n ] / [ (1+i)^n - 1 ]
     */
    private void gerarParcelasPrice(Emprestimo emp, BigDecimal valor, int qtdParcelas, BigDecimal taxa) {
        List<Parcela> parcelas = new ArrayList<>();
        
        BigDecimal fator = BigDecimal.ONE.add(taxa).pow(qtdParcelas, MathContext.DECIMAL128);
        BigDecimal valorParcela;
        if (taxa.signum() == 0) {
            valorParcela = valor.divide(BigDecimal.valueOf(qtdParcelas), 2, RoundingMode.HALF_UP);
        } else {
            BigDecimal fatorParcelamento = fator.subtract(BigDecimal.ONE);
            BigDecimal jurosCompostos = taxa.multiply(fator, MathContext.DECIMAL128);
            BigDecimal numerador = valor.multiply(jurosCompostos, MathContext.DECIMAL128);
            valorParcela = numerador.divide(fatorParcelamento, 2, RoundingMode.HALF_UP);
        }
        LocalDate vencimento = LocalDate.now().plusMonths(1);
        
        for (int j = 1; j <= qtdParcelas; j++) {
            Parcela p = new Parcela();
            p.setEmprestimoId(emp.getId());
            p.setNumeroParcela(j);
            p.setValor(valorParcela);
            p.setDataVencimento(vencimento);
            p.setStatus("PENDENTE");
            parcelas.add(p);
            vencimento = vencimento.plusMonths(1);
        }
        
        parcelaRepository.saveAll(parcelas);
    }
}

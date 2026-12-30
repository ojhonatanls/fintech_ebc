// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.ledger;

import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.transacao.Transacao;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class LancamentoContabilService {

    private final LancamentoContabilRepository lancamentoRepository;

    public LancamentoContabilService(LancamentoContabilRepository lancamentoRepository) {
        this.lancamentoRepository = lancamentoRepository;
    }

    @Transactional
    public void registrarTransferencia(Transacao transacao, Conta origem, Conta destino, BigDecimal valor) {
        valor = validarOperacao(transacao, valor);
        if (origem == null || destino == null || origem.getId() == null || destino.getId() == null
                || origem.getId().equals(destino.getId())) {
            throw new BusinessException("Contas invalidas para lancamento contabil");
        }
        garantirSemLancamentosAnteriores(transacao.getId());

        LocalDateTime criadoEm = transacao.getCriadoEm();
        lancamentoRepository.saveAll(List.of(
                criar(transacao.getId(), origem.getId(), null, "DEBITO", valor, criadoEm),
                criar(transacao.getId(), destino.getId(), null, "CREDITO", valor, criadoEm)));
    }

    @Transactional
    public void registrarMovimentoExterno(
            Transacao transacao,
            Conta conta,
            BigDecimal valor,
            String ladoConta,
            String contaContabil) {
        valor = validarOperacao(transacao, valor);
        if (conta == null || conta.getId() == null || contaContabil == null || contaContabil.isBlank()) {
            throw new BusinessException("Dados incompletos para lancamento contabil");
        }
        if (contaContabil.length() > 60) {
            throw new BusinessException("Conta contabil excede o limite permitido");
        }
        if (!"DEBITO".equals(ladoConta) && !"CREDITO".equals(ladoConta)) {
            throw new BusinessException("Natureza do lancamento contabil invalida");
        }
        garantirSemLancamentosAnteriores(transacao.getId());

        String ladoContraPartida = "DEBITO".equals(ladoConta) ? "CREDITO" : "DEBITO";
        LocalDateTime criadoEm = transacao.getCriadoEm();
        lancamentoRepository.saveAll(List.of(
                criar(transacao.getId(), conta.getId(), null, ladoConta, valor, criadoEm),
                criar(transacao.getId(), null, contaContabil, ladoContraPartida, valor, criadoEm)));
    }

    @Transactional
    public void registrarOperacaoContabil(
            Transacao transacao,
            BigDecimal valor,
            String contaDebito,
            String contaCredito) {
        valor = validarOperacao(transacao, valor);
        if (contaDebito == null || contaDebito.isBlank()
                || contaCredito == null || contaCredito.isBlank()
                || contaDebito.length() > 60 || contaCredito.length() > 60
                || contaDebito.equals(contaCredito)) {
            throw new BusinessException("Contas contabeis invalidas para lancamento");
        }
        garantirSemLancamentosAnteriores(transacao.getId());

        LocalDateTime criadoEm = transacao.getCriadoEm();
        lancamentoRepository.saveAll(List.of(
                criar(transacao.getId(), null, contaDebito, "DEBITO", valor, criadoEm),
                criar(transacao.getId(), null, contaCredito, "CREDITO", valor, criadoEm)));
    }

    private BigDecimal validarOperacao(Transacao transacao, BigDecimal valor) {
        if (transacao == null || transacao.getId() == null) {
            throw new BusinessException("Transacao precisa estar persistida antes do lancamento");
        }
        if (valor == null || valor.signum() <= 0) {
            throw new BusinessException("Valor contabil deve ser positivo e ter ate duas casas decimais");
        }
        try {
            return valor.setScale(2, java.math.RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw new BusinessException("Valor contabil deve ser positivo e ter ate duas casas decimais");
        }
    }

    private void garantirSemLancamentosAnteriores(Long transacaoId) {
        if (lancamentoRepository.existsByTransacaoId(transacaoId)) {
            throw new BusinessException("Transacao ja possui lancamentos contabeis");
        }
    }

    private LancamentoContabil criar(
            Long transacaoId,
            Long contaId,
            String contaContabil,
            String lado,
            BigDecimal valor,
            LocalDateTime criadoEm) {
        LancamentoContabil lancamento = new LancamentoContabil();
        lancamento.setTransacaoId(transacaoId);
        lancamento.setContaId(contaId);
        lancamento.setContaContabil(contaContabil);
        lancamento.setLado(lado);
        lancamento.setValor(valor);
        lancamento.setCriadoEm(criadoEm == null ? LocalDateTime.now() : criadoEm);
        return lancamento;
    }
}

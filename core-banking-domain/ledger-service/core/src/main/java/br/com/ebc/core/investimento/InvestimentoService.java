// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.investimento;

import br.com.ebc.core.bolsa.BolsaService;
import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import br.com.ebc.core.ledger.LancamentoContabilService;
import br.com.ebc.core.ledger.OutboxEventService;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class InvestimentoService {

    @Autowired
    private AtivoRepository ativoRepository;

    @Autowired
    private CarteiraRepository carteiraRepository;

    @Autowired
    private PosicaoRepository posicaoRepository;

    @Autowired
    private ContaRepository contaRepository;

    @Autowired
    private BolsaService bolsaService;

    @Autowired
    private TransacaoRepository transacaoRepository;

    @Autowired
    private LancamentoContabilService lancamentoContabilService;

    @Autowired
    private OutboxEventService outboxEventService;

    @Transactional
    public void comprarAtivo(Long clienteId, String codigoAtivo, int quantidade) {
        if (clienteId == null || codigoAtivo == null || codigoAtivo.isBlank() || quantidade <= 0) {
            throw new BusinessException("Dados da ordem de investimento invalidos");
        }
        Ativo ativo = ativoRepository.findByCodigo(codigoAtivo);
        if (ativo == null || !ativo.getStatus().equals("ATIVO")) {
            throw new RuntimeException("Ativo indisponivel");
        }

        BigDecimal precoUnitario = bolsaService.obterCotacao(codigoAtivo);
        BigDecimal custoTotal = precoUnitario.multiply(BigDecimal.valueOf(quantidade));

        Conta conta = contaRepository.findByClienteIdForUpdate(clienteId).stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException("Conta ativa para investimento nao encontrada"));
        custoTotal = custoTotal.setScale(2, RoundingMode.HALF_UP);
        if (conta.getSaldo().compareTo(custoTotal) < 0) {
            throw new BusinessException("Saldo insuficiente para investimento");
        }

        // Debita da conta
        conta.setSaldo(conta.getSaldo().subtract(custoTotal));
        contaRepository.save(conta);

        // Atualiza ou cria carteira
        Carteira carteira = carteiraRepository.findByClienteId(clienteId);
        if (carteira == null) {
            carteira = new Carteira();
            carteira.setClienteId(clienteId);
            carteira.setSaldoTotal(BigDecimal.ZERO);
        }
        carteira = carteiraRepository.save(carteira);
        
        // Adiciona posição
        PosicaoInvestimento posicao = new PosicaoInvestimento();
        posicao.setCarteiraId(carteira.getId());
        posicao.setAtivoId(ativo.getId());
        posicao.setQuantidade(quantidade);
        posicao.setPrecoMedio(precoUnitario);
        posicao.setValorAtual(custoTotal);
        posicao.setDataCompra(LocalDateTime.now());
        
        posicaoRepository.save(posicao);
        
        // Atualiza saldo total da carteira (simplificado)
        carteira.setSaldoTotal(carteira.getSaldoTotal().add(custoTotal));
        carteiraRepository.save(carteira);

        Transacao transacao = new Transacao();
        transacao.setContaOrigemId(conta.getId());
        transacao.setValor(custoTotal);
        transacao.setTipo("COMPRA_INVESTIMENTO");
        transacao.setStatus("CONCLUIDA");
        transacao.setDescricao("Compra de " + quantidade + " unidade(s) de " + codigoAtivo);
        transacao.setCriadoEm(LocalDateTime.now());
        Transacao salva = transacaoRepository.save(transacao);
        lancamentoContabilService.registrarMovimentoExterno(
                salva, conta, custoTotal, "DEBITO", "CUSTODIA_INVESTIMENTOS_A_PAGAR");
        outboxEventService.enfileirarTransacao("INVESTIMENTO_ADQUIRIDO", salva);
    }

    public List<PosicaoInvestimento> extratoCarteira(Long clienteId) {
        Carteira carteira = carteiraRepository.findByClienteId(clienteId);
        if (carteira == null) return List.of();
        return posicaoRepository.findByCarteiraId(carteira.getId());
    }
}

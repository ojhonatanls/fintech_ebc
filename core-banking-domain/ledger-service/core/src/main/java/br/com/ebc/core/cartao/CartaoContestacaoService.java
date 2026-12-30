// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.cartao;

import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.ledger.LancamentoContabilService;
import br.com.ebc.core.ledger.OutboxEventService;
import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CartaoContestacaoService {
    private final CartaoRepository cartaoRepository;
    private final CartaoContestacaoRepository contestacaoRepository;
    private final TransacaoRepository transacaoRepository;
    private final LancamentoContabilService lancamentoContabilService;
    private final OutboxEventService outboxEventService;

    public CartaoContestacaoService(
            CartaoRepository cartaoRepository,
            CartaoContestacaoRepository contestacaoRepository,
            TransacaoRepository transacaoRepository,
            LancamentoContabilService lancamentoContabilService,
            OutboxEventService outboxEventService) {
        this.cartaoRepository = cartaoRepository;
        this.contestacaoRepository = contestacaoRepository;
        this.transacaoRepository = transacaoRepository;
        this.lancamentoContabilService = lancamentoContabilService;
        this.outboxEventService = outboxEventService;
    }

    @Transactional
    public CartaoContestacaoResponse abrir(
            Long cartaoId, CartaoContestacaoRequest request) {
        validarAbertura(request);
        UUID chave = request.chaveIdempotencia();
        var anterior = contestacaoRepository.findByChaveIdempotencia(chave);
        if (anterior.isPresent()) {
            CartaoContestacao contestacao = anterior.get();
            if (!contestacao.getCartaoId().equals(cartaoId)
                    || !contestacao.getTransacaoOriginalId().equals(request.transacaoId())
                    || contestacao.getValor().compareTo(dinheiro(request.valor())) != 0) {
                throw new BusinessException("Chave de idempotencia ja utilizada em outra contestacao");
            }
            return resposta(contestacao);
        }

        Cartao cartao = cartaoRepository.findById(cartaoId)
                .orElseThrow(() -> new BusinessException("Cartao nao encontrado"));
        if (!"ATIVO".equals(cartao.getStatus()) || !"CREDITO".equals(cartao.getTipo())) {
            throw new BusinessException("Cartao nao disponivel para contestacao");
        }
        Transacao original = transacaoRepository.findById(request.transacaoId())
                .orElseThrow(() -> new BusinessException("Transacao original nao encontrada"));
        if (!original.getCartaoId().equals(cartaoId)
                || !original.getTipo().startsWith("COMPRA_CARTAO_CREDITO")
                || !"CONCLUIDA".equals(original.getStatus())) {
            throw new BusinessException("Transacao nao pode ser contestada");
        }
        BigDecimal valor = dinheiro(request.valor());
        if (valor.compareTo(original.getValor()) > 0) {
            throw new BusinessException("Contestacao excede o valor da compra");
        }

        LocalDateTime agora = LocalDateTime.now();
        CartaoContestacao contestacao = new CartaoContestacao();
        contestacao.setContestacaoId(UUID.randomUUID());
        contestacao.setChaveIdempotencia(chave);
        contestacao.setTransacaoOriginalId(original.getId());
        contestacao.setCartaoId(cartaoId);
        contestacao.setValor(valor);
        contestacao.setMotivo(request.motivo().trim());
        contestacao.setStatus(CartaoContestacao.ABERTA);
        contestacao.setAbertaEm(agora);
        CartaoContestacao salva = contestacaoRepository.save(contestacao);
        return resposta(salva);
    }

    @Transactional
    public CartaoContestacaoResponse decidir(
            UUID contestacaoId, CartaoContestacaoDecisaoRequest request) {
        if (request == null || request.resolucao() == null
                || request.resolucao().isBlank()) {
            throw new BusinessException("Resolucao da contestacao obrigatoria");
        }
        CartaoContestacao contestacao = contestacaoRepository
                .findByContestacaoIdForUpdate(contestacaoId)
                .orElseThrow(() -> new BusinessException("Contestacao nao encontrada"));
        if (!CartaoContestacao.ABERTA.equals(contestacao.getStatus())) {
            return resposta(contestacao);
        }

        LocalDateTime agora = LocalDateTime.now();
        contestacao.setResolucao(request.resolucao().trim());
        contestacao.setDecididaEm(agora);
        if (!request.aceita()) {
            contestacao.setStatus(CartaoContestacao.NEGADA);
            return resposta(contestacaoRepository.save(contestacao));
        }

        Cartao cartao = cartaoRepository.findById(contestacao.getCartaoId())
                .orElseThrow(() -> new BusinessException("Cartao nao encontrado"));
        if (cartao.getSaldoDevedor().compareTo(contestacao.getValor()) < 0) {
            throw new BusinessException("Saldo devedor insuficiente para o estorno");
        }
        Transacao estorno = new Transacao();
        estorno.setContaOrigemId(cartao.getContaId());
        estorno.setCartaoId(cartao.getId());
        estorno.setChaveIdempotencia(contestacao.getChaveIdempotencia());
        estorno.setValor(contestacao.getValor());
        estorno.setTipo("ESTORNO_CONTESTACAO_CARTAO_CREDITO");
        estorno.setStatus("CONCLUIDA");
        estorno.setDescricao("Estorno da contestacao " + contestacao.getContestacaoId());
        estorno.setCriadoEm(agora);
        estorno.setNossoNumero(contestacao.getContestacaoId().toString());
        Transacao salvo = transacaoRepository.save(estorno);

        cartao.setSaldoDevedor(cartao.getSaldoDevedor()
                .subtract(contestacao.getValor()).setScale(2, RoundingMode.UNNECESSARY));
        cartaoRepository.save(cartao);
        contestacao.setStatus(CartaoContestacao.ACEITA);
        CartaoContestacao salva = contestacaoRepository.save(contestacao);
        lancamentoContabilService.registrarOperacaoContabil(
                salvo,
                contestacao.getValor(),
                "EMISSORES_CARTAO_A_PAGAR",
                "CARTAO_A_RECEBER");
        outboxEventService.enfileirarTransacao("CONTESTACAO_CARTAO_ACEITA", salvo);
        return resposta(salva);
    }

    private void validarAbertura(CartaoContestacaoRequest request) {
        if (request == null || request.transacaoId() == null
                || request.valor() == null || request.chaveIdempotencia() == null
                || request.motivo() == null || request.motivo().isBlank()) {
            throw new BusinessException("Dados da contestacao invalidos");
        }
    }

    private BigDecimal dinheiro(BigDecimal valor) {
        if (valor.signum() <= 0) {
            throw new BusinessException("Valor da contestacao deve ser positivo");
        }
        try {
            return valor.setScale(2, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException exception) {
            throw new BusinessException("Valor deve ter no maximo duas casas decimais");
        }
    }

    private CartaoContestacaoResponse resposta(CartaoContestacao contestacao) {
        return new CartaoContestacaoResponse(
                contestacao.getContestacaoId(),
                contestacao.getTransacaoOriginalId(),
                contestacao.getCartaoId(),
                contestacao.getValor(),
                contestacao.getStatus(),
                contestacao.getResolucao(),
                contestacao.getAbertaEm(),
                contestacao.getDecididaEm());
    }
}

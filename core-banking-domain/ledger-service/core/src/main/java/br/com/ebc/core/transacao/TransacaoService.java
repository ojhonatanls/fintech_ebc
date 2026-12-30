// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.transacao;

import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.conta.Conta;
import br.com.ebc.core.conta.ContaRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.DateTimeException;
import java.time.format.DateTimeParseException;
import java.util.Objects;

@Service
public class TransacaoService {

    private static final int TAMANHO_MAXIMO_PAGINA = 100;

    @Autowired
    private TransacaoRepository transacaoRepository;

    @Autowired
    private ContaRepository contaRepository;

    public Page<Transacao> obterExtratoPaginado(
            Long contaId,
            int page,
            int size,
            Long clienteId) {
        validarContaDoTitular(contaId, clienteId);
        if (page < 0 || size < 1 || size > TAMANHO_MAXIMO_PAGINA) {
            throw new BusinessException("Parâmetros de paginação inválidos.");
        }

        PageRequest paginacao = PageRequest.of(
                page,
                size,
                Sort.by(Sort.Direction.DESC, "criadoEm").and(Sort.by("id")));
        return transacaoRepository.buscarExtratoPorConta(contaId, paginacao);
    }

    public java.util.List<Transacao> buscarPorPeriodo(
            Long contaId,
            String dataInicio,
            String dataFim,
            Long clienteId) {
        validarContaDoTitular(contaId, clienteId);

        LocalDate inicio;
        LocalDate fim;
        try {
            inicio = LocalDate.parse(dataInicio);
            fim = LocalDate.parse(dataFim);
        } catch (DateTimeParseException | NullPointerException e) {
            throw new BusinessException("As datas devem estar no formato AAAA-MM-DD.");
        }
        if (fim.isBefore(inicio)) {
            throw new BusinessException("A data final deve ser igual ou posterior à inicial.");
        }

        LocalDateTime inicioInclusivo = inicio.atStartOfDay();
        LocalDateTime fimExclusivo;
        try {
            fimExclusivo = fim.plusDays(1).atStartOfDay();
        } catch (DateTimeException | ArithmeticException e) {
            throw new BusinessException("O período informado está fora do intervalo permitido.");
        }
        return transacaoRepository.buscarPorContaEPeriodo(contaId, inicioInclusivo, fimExclusivo);
    }

    private Conta validarContaDoTitular(Long contaId, Long clienteId) {
        if (contaId == null || clienteId == null) {
            throw new BusinessException("Conta não encontrada.");
        }
        Conta conta = contaRepository.findById(contaId)
                .orElseThrow(() -> new BusinessException("Conta não encontrada."));
        if (!Objects.equals(conta.getClienteId(), clienteId)) {
            throw new BusinessException("Conta não encontrada.");
        }
        return conta;
    }
}

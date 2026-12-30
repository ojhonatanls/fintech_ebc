// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.conta;

import br.com.ebc.core.common.exception.BusinessException;
import br.com.ebc.core.common.money.MoneyUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

/**
 * Serviço de Gestão de Contas Correntes.
 * Lida com bloqueios, desbloqueios, portabilidade e extratos consolidados.
 */
@Service
public class ContaService {

    @Autowired
    private ContaRepository contaRepository;

    public Conta buscarPorNumero(String numero) {
        return contaRepository.findByNumero(numero);
    }

    public List<Conta> buscarPorCliente(Long clienteId) {
        return contaRepository.findByClienteId(clienteId);
    }

    @Transactional
    public void bloquearConta(Long contaId, String motivo) {
        Conta conta = contaRepository.findById(contaId)
                .orElseThrow(() -> new BusinessException("Conta não encontrada"));
        
        if ("BLOQUEADA_JUDICIAL".equals(motivo) || "FRAUDE_DETECTADA".equals(motivo)) {
            conta.setStatus("BLOQUEADA");
            contaRepository.save(conta);
        } else {
            throw new BusinessException("Motivo de bloqueio inválido para esta operação.");
        }
    }

    public BigDecimal consultarSaldoDisponivel(Long contaId) {
        Conta conta = contaRepository.findById(contaId)
                .orElseThrow(() -> new BusinessException("Conta não encontrada"));
        
        // Em um sistema real, aqui subtrairíamos cheques emitidos e não compensados
        return conta.getSaldo();
    }

    public String gerarExtratoFormatado(Long contaId) {
        // Simulação de geração de PDF/HTML para o cliente
        return "Extrato da conta " + contaId + " gerado com sucesso em " + MoneyUtils.format(BigDecimal.ZERO);
    }
}

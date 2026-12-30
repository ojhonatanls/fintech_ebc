// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.agendamento;

import br.com.ebc.core.investimento.PosicaoInvestimento;
import br.com.ebc.core.investimento.PosicaoRepository;
import br.com.ebc.core.bolsa.BolsaService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

/**
 * Scheduler de Tarefas Pesadas (Batch Processing).
 * Responsável por atualizações em massa que não podem ocorrer em tempo real.
 */
@Component
public class BatchScheduler {

    @Autowired
    private PosicaoRepository posicaoRepository;

    @Autowired
    private BolsaService bolsaService;

    /**
     * Atualiza o valor de mercado das carteiras de investimento.
     * Roda a cada 60 segundos para simular alta frequência.
     * NOTA: Contém dívida técnica intencional (N+1 query) para simular legado.
     */
    @Scheduled(fixedRate = 60000)
    @Transactional
    public void atualizarValoresMercado() {
        System.out.println("[BATCH] Iniciando mark-to-market das carteiras...");
        List<PosicaoInvestimento> posicoes = posicaoRepository.findAll();
        
        for (PosicaoInvestimento p : posicoes) {
            // Gambiarra legada: busca o ativo novamente dentro do loop
            String codigoAtivo = "EBC11"; // Hardcoded para simplificar o exemplo massivo
            BigDecimal novaCotacao = bolsaService.obterCotacao(codigoAtivo);
            
            p.setValorAtual(novaCotacao.multiply(BigDecimal.valueOf(p.getQuantidade())));
            posicaoRepository.save(p);
        }
        System.out.println("[BATCH] Atualização concluída para " + posicoes.size() + " posições.");
    }
}

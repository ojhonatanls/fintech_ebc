// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.compliance;

import br.com.ebc.core.transacao.Transacao;
import br.com.ebc.core.transacao.TransacaoRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class PldMonitorService {

    @Autowired
    private TransacaoRepository transacaoRepository;

    @Autowired
    private AlertaPldRepository alertaPldRepository;

    // Thresholds hardcoded para detecção de fraude
    private static final BigDecimal LIMITE_SUSPEITO = new BigDecimal("50000");
    private static final int MAX_TRANSACOES_HORA = 10;

    public List<AlertaPld> buscarAlertasPorCliente(Long clienteId) {
        return alertaPldRepository.findByClienteId(clienteId);
    }

    public Map<String, Object> gerarRelatorioMensal() {
        LocalDateTime inicio = LocalDate.now().withDayOfMonth(1).atStartOfDay();
        List<AlertaPld> alertas = alertaPldRepository.findByCriadoEmGreaterThanEqual(inicio);
        long alertasAbertos = alertas.stream()
            .filter(alerta -> "ABERTO".equals(alerta.getStatus()))
            .count();

        Map<String, Object> relatorio = new LinkedHashMap<>();
        relatorio.put("inicioPeriodo", inicio);
        relatorio.put("totalAlertas", alertas.size());
        relatorio.put("alertasAbertos", alertasAbertos);
        relatorio.put("alertas", alertas);
        return relatorio;
    }

    @Scheduled(fixedRate = 300000) // Roda a cada 5 minutos
    @Transactional
    public void monitorarTransacoes() {
        System.out.println("[PLD] Iniciando monitoramento de transacoes...");
        
        // Busca transacoes recentes (ultimos 10 min simulados)
        // Em um sistema real, isso usaria window functions ou stream processing
        List<Transacao> recentes = transacaoRepository.findAll(); 
        
        for (Transacao t : recentes) {
            // Regra 1: Valor alto
            if (t.getValor().compareTo(LIMITE_SUSPEITO) > 0) {
                criarAlerta(t.getContaOrigemId(), t.getId(), t.getValor(), "VALOR_ACIMA_DO_LIMITE");
            }
            
            // Regra 2: Frequencia alta (simplificada: conta quantas vezes aparece)
            long count = recentes.stream()
                .filter(tr -> tr.getContaOrigemId().equals(t.getContaOrigemId()))
                .count();
                
            if (count > MAX_TRANSACOES_HORA) {
                 criarAlerta(t.getContaOrigemId(), t.getId(), t.getValor(), "ALTA_FREQUENCIA");
            }
        }
        System.out.println("[PLD] Monitoramento finalizado.");
    }

    private void criarAlerta(Long clienteId, Long transacaoId, BigDecimal valor, String motivo) {
        // Evita duplicidade simples
        if (alertaPldRepository.findByTransacaoIdAndMotivo(transacaoId, motivo).isEmpty()) {
            AlertaPld alerta = new AlertaPld();
            alerta.setClienteId(clienteId);
            alerta.setTransacaoId(transacaoId);
            alerta.setValorEnvolvido(valor);
            alerta.setMotivo(motivo);
            alerta.setStatus("ABERTO");
            alerta.setCriadoEm(LocalDateTime.now());
            alertaPldRepository.save(alerta);
            System.err.println("[ALERTA PLD] Gerado para cliente " + clienteId + ": " + motivo);
        }
    }
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.bolsa;

import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

@Service
public class BolsaService {

    private final Map<String, BigDecimal> cotacoes = new HashMap<>();

    public BolsaService() {
        // Inicializa com valores fake
        cotacoes.put("EBC11", new BigDecimal("100.00"));
        cotacoes.put("TESOURO", new BigDecimal("1000.00"));
    }

    public BigDecimal obterCotacao(String codigo) {
        BigDecimal atual = cotacoes.get(codigo);
        if (atual == null) {
            return null;
        }

        // Simula volatilidade de mercado
        Random r = new Random();
        double variacao = (r.nextDouble() - 0.5) * 0.02; // +/- 1%
        BigDecimal novaCotacao = atual.multiply(BigDecimal.valueOf(1 + variacao));
        cotacoes.put(codigo, novaCotacao);
        return novaCotacao;
    }

    public Map<String, BigDecimal> getIndicesPrincipais() {
        return Map.copyOf(cotacoes);
    }
}

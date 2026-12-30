// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.openfinance;

import br.com.ebc.core.common.exception.BusinessException;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public enum EscopoOpenFinance {
    ACCOUNTS_BASIC,
    ACCOUNTS_BALANCES,
    ACCOUNTS_TRANSACTIONS,
    CREDIT_CARDS,
    CREDIT_CARD_TRANSACTIONS,
    INVESTMENTS,
    LOANS;

    public String codigo() {
        return name();
    }

    public static EscopoOpenFinance interpretar(String valor) {
        if (valor == null || valor.isBlank()) {
            throw new BusinessException("Escopo Open Finance obrigatorio");
        }
        try {
            return valueOf(valor.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new BusinessException("Escopo Open Finance nao suportado");
        }
    }

    public static List<EscopoOpenFinance> normalizar(List<String> valores) {
        if (valores == null || valores.isEmpty()) {
            throw new BusinessException("Informe ao menos um escopo Open Finance");
        }
        Set<EscopoOpenFinance> unicos = EnumSet.noneOf(EscopoOpenFinance.class);
        for (String valor : valores) {
            unicos.add(interpretar(valor));
        }
        List<EscopoOpenFinance> normalizados = new ArrayList<>(unicos);
        normalizados.sort(Comparator.comparing(EscopoOpenFinance::codigo));
        return List.copyOf(normalizados);
    }
}

package br.com.ebc.core.openfinance;

import java.util.List;

public record ConsentimentoOpenFinanceRequest(
        Long clienteId,
        String instituicaoDestino,
        List<String> escopos) {
}

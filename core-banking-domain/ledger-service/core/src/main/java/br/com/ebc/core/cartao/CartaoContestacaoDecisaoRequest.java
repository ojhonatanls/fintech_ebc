package br.com.ebc.core.cartao;

public record CartaoContestacaoDecisaoRequest(
        boolean aceita,
        String resolucao) {
}

package br.com.ebc.core.cartao;

import java.util.List;

public record FaturaCartaoDetalhe(FaturaCartao fatura, List<FaturaCartaoItem> itens) {
}

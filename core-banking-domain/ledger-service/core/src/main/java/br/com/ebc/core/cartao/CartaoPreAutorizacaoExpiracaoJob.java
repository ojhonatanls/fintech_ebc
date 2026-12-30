// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.cartao;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class CartaoPreAutorizacaoExpiracaoJob {

    private final CartaoPreAutorizacaoService service;

    public CartaoPreAutorizacaoExpiracaoJob(CartaoPreAutorizacaoService service) {
        this.service = service;
    }

    @Scheduled(fixedDelayString = "${ebc.card.pre-authorization-expiry-interval-ms:60000}")
    public void expirarRetencoes() {
        service.expirarRetencoesVencidas();
    }
}

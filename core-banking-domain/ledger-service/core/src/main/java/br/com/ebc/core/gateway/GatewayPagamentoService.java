// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.gateway;

import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.util.Random;

@Service
public class GatewayPagamentoService {

    // Simula comunicação com adquirente externa
    public boolean autorizarCompra(String numeroCartao, String cvv, BigDecimal valor) {
        // Simulação ingênua: 90% de chance de sucesso
        Random rand = new Random();
        if (rand.nextInt(100) < 10) {
            throw new RuntimeException("Timeout na comunicacao com a adquirente");
        }
        return true;
    }

    public void estornarTransacao(String transacaoId) {
        if (transacaoId == null || transacaoId.isBlank()) {
            throw new IllegalArgumentException("ID da transacao e obrigatorio");
        }
        System.out.println("Solicitando estorno da transacao " + transacaoId);
    }
}

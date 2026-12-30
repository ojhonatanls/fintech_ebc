// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.credit;

import br.com.ebc.credit.auth.AuthorizationEngine;
import br.com.ebc.credit.limit.LimitManager;
import br.com.ebc.credit.network.MastercardGateway;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CreditCardDomainTest {

    @Test
    void autorizacaoEReprodutivelEAplicaRegrasDeCategoriaEValor() {
        AuthorizationEngine engine = new AuthorizationEngine();

        assertTrue(engine.authorizeTransaction("tok_cartao_123", new BigDecimal("250.00"), "5411"));
        assertFalse(engine.authorizeTransaction("tok_cartao_123", new BigDecimal("15000.00"), "5411"));
        assertFalse(engine.authorizeTransaction("tok_cartao_123", new BigDecimal("10.00"), "6011"));
        assertFalse(engine.authorizeTransaction("tok_cartao_123", new BigDecimal("10.00"), "xx"));
    }

    @Test
    void limiteDeCreditoValidaClienteEScore() {
        LimitManager manager = new LimitManager();

        assertEquals(new BigDecimal("50000.00"), manager.adjustLimit(9L, 801));
        assertEquals(new BigDecimal("5000.00"), manager.adjustLimit(9L, 800));
        assertThrows(IllegalArgumentException.class, () -> manager.adjustLimit(0L, 800));
        assertThrows(IllegalArgumentException.class, () -> manager.adjustLimit(9L, Double.NaN));
    }

    @Test
    void gatewayRepassaTokenEValorEDevolveRecusaDaRede() {
        AtomicBoolean chamada = new AtomicBoolean();
        MastercardGateway gateway = new MastercardGateway((token, valor) -> {
            chamada.set(true);
            assertEquals("tok_cartao_123", token);
            assertEquals(new BigDecimal("20.00"), valor);
            return new MastercardGateway.AuthorizationResponse(false, null, "05");
        });

        assertFalse(gateway.sendAuthorizationRequest("tok_cartao_123", new BigDecimal("20")));
        assertTrue(chamada.get());
    }

    @Test
    void gatewayNaoEnviaValorComFracaoIncompativelComCentavos() {
        AtomicBoolean chamada = new AtomicBoolean();
        MastercardGateway gateway = new MastercardGateway((token, valor) -> {
            chamada.set(true);
            return new MastercardGateway.AuthorizationResponse(true, "A123", "00");
        });

        assertThrows(IllegalArgumentException.class,
                () -> gateway.authorize("tok_cartao_123", new BigDecimal("10.001")));
        assertFalse(chamada.get());
    }
}

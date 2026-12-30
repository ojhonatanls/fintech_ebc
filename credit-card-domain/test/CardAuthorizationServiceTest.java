// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.credit;

import br.com.ebc.credit.auth.AuthorizationEngine;
import br.com.ebc.credit.auth.CardAuthorizationService;
import br.com.ebc.credit.network.MastercardGateway;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CardAuthorizationServiceTest {

    @Test
    void enviaParaRedeSomenteAposAprovacaoDeRisco() {
        AtomicInteger chamadasDaRede = new AtomicInteger();
        CardAuthorizationService service = service((token, amount) -> {
            chamadasDaRede.incrementAndGet();
            return new MastercardGateway.AuthorizationResponse(true, "AUTH-301", "00");
        });

        CardAuthorizationService.AuthorizationResult result = service.authorize(
                new CardAuthorizationService.AuthorizationRequest(
                        "token-301", new BigDecimal("450.00"), "5411"));

        assertTrue(result.authorized());
        assertEquals("AUTH-301", result.authorizationCode());
        assertEquals("AUTORIZACAO_APROVADA", result.reason());
        assertEquals(new BigDecimal("0.10"), result.riskScore());
        assertEquals(1, chamadasDaRede.get());
    }

    @Test
    void recusaPorRiscoSemConsultarRede() {
        AtomicInteger chamadasDaRede = new AtomicInteger();
        CardAuthorizationService service = service((token, amount) -> {
            chamadasDaRede.incrementAndGet();
            return new MastercardGateway.AuthorizationResponse(true, "AUTH-302", "00");
        });

        CardAuthorizationService.AuthorizationResult result = service.authorize(
                new CardAuthorizationService.AuthorizationRequest(
                        "token-302", new BigDecimal("10000.01"), "5411"));

        assertFalse(result.authorized());
        assertEquals("VALOR_EXIGE_ANALISE_ADICIONAL", result.reason());
        assertEquals(0, chamadasDaRede.get());
    }

    @Test
    void propagaRecusaDaRedeSemCodigoDeAutorizacao() {
        CardAuthorizationService service = service((token, amount) ->
                new MastercardGateway.AuthorizationResponse(false, null, "05"));

        CardAuthorizationService.AuthorizationResult result = service.authorize(
                new CardAuthorizationService.AuthorizationRequest(
                        "token-303", new BigDecimal("450.00"), "5411"));

        assertFalse(result.authorized());
        assertEquals("05", result.reason());
        assertNull(result.authorizationCode());
    }

    @Test
    void rejeitaAprovacaoDaRedeSemCodigoDeAutorizacao() {
        CardAuthorizationService service = service((token, amount) ->
                new MastercardGateway.AuthorizationResponse(true, " ", "00"));

        assertThrows(IllegalStateException.class, () -> service.authorize(
                new CardAuthorizationService.AuthorizationRequest(
                        "token-304", new BigDecimal("450.00"), "5411")));
    }

    private CardAuthorizationService service(
            MastercardGateway.AuthorizationTransport transport) {
        return new CardAuthorizationService(
                new AuthorizationEngine(), new MastercardGateway(transport));
    }
}

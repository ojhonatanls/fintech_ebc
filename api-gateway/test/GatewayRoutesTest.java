// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "ebc.services.ledger=http://ledger.test:8080",
                "ebc.services.pix=http://pix.test:8081",
                "ebc.services.credit=http://credit.test:8082",
                "ebc.services.bff=http://bff.test:8083"
        })
class GatewayRoutesTest {

    @Autowired
    private RouteLocator routeLocator;

    @Test
    void carregaRotasDoArquivoDeConfiguracao() {
        Map<String, Route> rotas = routeLocator.getRoutes()
                .collectList()
                .block(Duration.ofSeconds(5))
                .stream()
                .collect(Collectors.toMap(Route::getId, rota -> rota));

        assertEquals(4, rotas.size());
        assertEquals("http://ledger.test:8080", rotas.get("ledger-service").getUri().toString());
        assertEquals("http://pix.test:8081", rotas.get("pix-service").getUri().toString());
        assertEquals("http://credit.test:8082", rotas.get("credit-service").getUri().toString());
        assertEquals("http://bff.test:8083", rotas.get("mobile-bff").getUri().toString());
    }

    @Test
    void reconheceSolicitacaoDoExtratoNaRotaDoLedger() {
        Route rota = routeLocator.getRoutes()
                .filter(route -> "ledger-service".equals(route.getId()))
                .blockFirst(Duration.ofSeconds(5));
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/ledger/transacoes/extrato/42").build());

        assertTrue(Boolean.TRUE.equals(
                Mono.from(rota.getPredicate().apply(exchange)).block(Duration.ofSeconds(5))));
    }

    @Test
    void reconheceTransferenciaPixNaRotaDoDominioPix() {
        Route rota = routeLocator.getRoutes()
                .filter(route -> "pix-service".equals(route.getId()))
                .blockFirst(Duration.ofSeconds(5));
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/pix/transferencias").build());

        assertTrue(Boolean.TRUE.equals(
                Mono.from(rota.getPredicate().apply(exchange)).block(Duration.ofSeconds(5))));
    }

    @Test
    void reconheceDevolucaoPixNaRotaDoDominioPix() {
        Route rota = routeLocator.getRoutes()
                .filter(route -> "pix-service".equals(route.getId()))
                .blockFirst(Duration.ofSeconds(5));
        var exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/pix/devolucoes").build());

        assertTrue(Boolean.TRUE.equals(
                Mono.from(rota.getPredicate().apply(exchange)).block(Duration.ofSeconds(5))));
    }
}

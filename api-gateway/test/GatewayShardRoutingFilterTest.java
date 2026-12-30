// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

class GatewayShardRoutingFilterTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(3);

    @Test
    void validaContratoDeRoteamentoProduzidoPeloShardRouterPython() {
        Map<String, Object> response = Map.of(
                "schemaVersion", "1.0",
                "tenantId", "tenant-842",
                "shardId", "shard-b",
                "topologyGeneration", 7,
                "decisionDigest",
                "b2c969b64ae544364bc1abd329a3d1d75611b5c214843be4654749c50e62b735");

        ShardRoutingDecisionContract decision =
                ShardRoutingDecisionContract.fromMap(response, "tenant-842");

        assertEquals("shard-b", decision.shardId());
        assertEquals(7, decision.topologyGeneration());
        assertEquals(
                "b2c969b64ae544364bc1abd329a3d1d75611b5c214843be4654749c50e62b735",
                decision.decisionDigest());
    }

    @Test
    void encaminhaDecisaoERemoveCabecalhosDeShardForjados() {
        String response = """
                {"schemaVersion":"1.0","tenantId":"tenant-842","shardId":"shard-b","topologyGeneration":7,"decisionDigest":"b2c969b64ae544364bc1abd329a3d1d75611b5c214843be4654749c50e62b735"}
                """;
        GatewayShardRoutingFilter filter = filter(response, new AtomicInteger());
        MockServerWebExchange exchange = exchange(
                "ledger-service",
                MockServerHttpRequest.get("/api/ledger/accounts")
                        .header(GatewayShardRoutingFilter.TENANT_ID, "tenant-842")
                        .header(GatewayShardRoutingFilter.SHARD_ID, "shard-attacker")
                        .header(GatewayShardRoutingFilter.SHARD_GENERATION, "999")
                        .build());

        filter.filter(exchange, forwarded -> {
            assertEquals(
                    "shard-b",
                    forwarded.getRequest().getHeaders()
                            .getFirst(GatewayShardRoutingFilter.SHARD_ID));
            assertEquals(
                    "7",
                    forwarded.getRequest().getHeaders()
                            .getFirst(GatewayShardRoutingFilter.SHARD_GENERATION));
            assertEquals(
                    "tenant-842",
                    forwarded.getRequest().getHeaders()
                            .getFirst(GatewayShardRoutingFilter.TENANT_ID));
            forwarded.getResponse().setStatusCode(HttpStatus.OK);
            return forwarded.getResponse().setComplete();
        }).block(TIMEOUT);

        assertEquals(HttpStatus.OK, exchange.getResponse().getStatusCode());
    }

    @Test
    void recusaRespostaComDigestInvalidoAntesDeEncaminhar() {
        String response = """
                {"schemaVersion":"1.0","tenantId":"tenant-842","shardId":"shard-b","topologyGeneration":7,"decisionDigest":"0000000000000000000000000000000000000000000000000000000000000000"}
                """;
        GatewayShardRoutingFilter filter = filter(response, new AtomicInteger());
        MockServerWebExchange exchange = exchange(
                "ledger-service",
                MockServerHttpRequest.get("/api/ledger/accounts")
                        .header(GatewayShardRoutingFilter.TENANT_ID, "tenant-842")
                        .build());
        AtomicInteger forwarded = new AtomicInteger();

        filter.filter(exchange, ignored -> {
            forwarded.incrementAndGet();
            return Mono.empty();
        }).block(TIMEOUT);

        assertEquals(HttpStatus.BAD_GATEWAY, exchange.getResponse().getStatusCode());
        assertEquals(0, forwarded.get());
    }

    @Test
    void traduzIndisponibilidadeDoRoteadorSemEncaminharParaUmShardArbitrario() {
        for (HttpStatus upstream : new HttpStatus[] {
                HttpStatus.INTERNAL_SERVER_ERROR,
                HttpStatus.SERVICE_UNAVAILABLE,
                HttpStatus.NOT_FOUND,
                HttpStatus.BAD_REQUEST}) {
            GatewayShardRoutingFilter filter = filterResponse(
                    Mono.just(ClientResponse.create(upstream).build()),
                    new AtomicInteger(),
                    TIMEOUT);
            MockServerWebExchange exchange = exchange(
                    "ledger-service",
                    MockServerHttpRequest.get("/api/ledger/accounts")
                            .header(GatewayShardRoutingFilter.TENANT_ID, "tenant-842")
                            .build());
            AtomicInteger forwarded = new AtomicInteger();

            filter.filter(exchange, ignored -> {
                forwarded.incrementAndGet();
                return Mono.empty();
            }).block(TIMEOUT);

            HttpStatus expected = upstream == HttpStatus.NOT_FOUND
                    ? HttpStatus.NOT_FOUND
                    : upstream.is5xxServerError()
                            ? HttpStatus.SERVICE_UNAVAILABLE
                            : HttpStatus.BAD_GATEWAY;
            assertEquals(expected, exchange.getResponse().getStatusCode());
            assertEquals(0, forwarded.get());
        }
    }

    @Test
    void devolveGatewayTimeoutQuandoOShardRouterNaoResponde() {
        GatewayShardRoutingFilter filter = filterResponse(
                Mono.never(),
                new AtomicInteger(),
                Duration.ofMillis(30));
        MockServerWebExchange exchange = exchange(
                "ledger-service",
                MockServerHttpRequest.get("/api/ledger/accounts")
                        .header(GatewayShardRoutingFilter.TENANT_ID, "tenant-842")
                        .build());
        AtomicInteger forwarded = new AtomicInteger();

        filter.filter(exchange, ignored -> {
            forwarded.incrementAndGet();
            return Mono.empty();
        }).block(TIMEOUT);

        assertEquals(HttpStatus.GATEWAY_TIMEOUT, exchange.getResponse().getStatusCode());
        assertEquals(0, forwarded.get());
    }

    @Test
    void rejeitaRotaFinanceiraSemTenantEIsolaRotasLegadas() {
        AtomicInteger routerCalls = new AtomicInteger();
        GatewayShardRoutingFilter filter = filter(
                """
                        {"schemaVersion":"1.0","tenantId":"tenant-842","shardId":"shard-b","topologyGeneration":7,"decisionDigest":"b2c969b64ae544364bc1abd329a3d1d75611b5c214843be4654749c50e62b735"}
                        """,
                routerCalls);
        MockServerWebExchange missingTenant = exchange(
                "ledger-service",
                MockServerHttpRequest.get("/api/ledger/accounts")
                        .header(GatewayShardRoutingFilter.SHARD_ID, "forged")
                        .build());
        AtomicInteger forwarded = new AtomicInteger();

        filter.filter(missingTenant, ignored -> {
            forwarded.incrementAndGet();
            return Mono.empty();
        }).block(TIMEOUT);

        assertEquals(HttpStatus.BAD_REQUEST, missingTenant.getResponse().getStatusCode());
        assertEquals(0, forwarded.get());

        MockServerWebExchange legacy = exchange(
                "pix-service",
                MockServerHttpRequest.get("/api/pix/transfers")
                        .header(GatewayShardRoutingFilter.SHARD_ID, "forged")
                        .header(GatewayShardRoutingFilter.SHARD_GENERATION, "999")
                        .build());
        filter.filter(legacy, value -> {
            forwarded.incrementAndGet();
            assertFalse(value.getRequest().getHeaders()
                    .containsKey(GatewayShardRoutingFilter.SHARD_ID));
            assertFalse(value.getRequest().getHeaders()
                    .containsKey(GatewayShardRoutingFilter.SHARD_GENERATION));
            value.getResponse().setStatusCode(HttpStatus.OK);
            return value.getResponse().setComplete();
        }).block(TIMEOUT);

        assertEquals(1, forwarded.get());
        assertEquals(0, routerCalls.get());
    }

    private GatewayShardRoutingFilter filter(
            String body,
            AtomicInteger routerCalls) {
        return filterResponse(
                Mono.just(ClientResponse.create(HttpStatus.OK)
                        .header(
                                "Content-Type",
                                MediaType.APPLICATION_JSON_VALUE)
                        .body(body)
                        .build()),
                routerCalls,
                TIMEOUT);
    }

    private GatewayShardRoutingFilter filterResponse(
            Mono<ClientResponse> response,
            AtomicInteger routerCalls,
            Duration timeout) {
        WebClient client = WebClient.builder()
                .exchangeFunction(request -> {
                    routerCalls.incrementAndGet();
                    assertEquals(
                            "/v1/tenant-routes",
                            request.url().getPath());
                    return response;
                })
                .build();
        return new GatewayShardRoutingFilter(
                client,
                "ledger-service",
                timeout);
    }

    private MockServerWebExchange exchange(
            String routeId,
            MockServerHttpRequest request) {
        MockServerWebExchange exchange =
                MockServerWebExchange.from(request);
        exchange.getAttributes().put(
                ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR,
                Route.async()
                        .id(routeId)
                        .uri("http://gateway.test")
                        .predicate(ignored -> true)
                        .build());
        return exchange;
    }
}

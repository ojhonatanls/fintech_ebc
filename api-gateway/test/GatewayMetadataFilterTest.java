// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

import reactor.core.publisher.SignalType;

class GatewayMetadataFilterTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final String VALID_TRACEPARENT =
            "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-03";

    @Test
    void propagaContextoW3cEDevolveMetadadosNaResposta() {
        GatewayMetadataFilter.GatewayRequestMetrics metrics =
                new GatewayMetadataFilter.GatewayRequestMetrics(8);
        GatewayMetadataFilter filter = new GatewayMetadataFilter(metrics);
        MockServerWebExchange exchange = exchangeWithTrace(VALID_TRACEPARENT);
        exchange.getAttributes().put(
                ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR,
                route("pix-service"));
        AtomicReference<String> requestId = new AtomicReference<>();
        AtomicReference<String> forwardedTrace = new AtomicReference<>();
        AtomicReference<String> forwardedTraceId = new AtomicReference<>();

        filter.filter(exchange, forwarded -> {
            requestId.set(forwarded.getRequest().getHeaders()
                    .getFirst(GatewayMetadataFilter.REQUEST_ID));
            forwardedTrace.set(forwarded.getRequest().getHeaders()
                    .getFirst(GatewayMetadataFilter.TRACEPARENT));
            forwardedTraceId.set(forwarded.getRequest().getHeaders()
                    .getFirst(GatewayMetadataFilter.TRACE_ID));
            forwarded.getResponse().setStatusCode(HttpStatus.ACCEPTED);
            return forwarded.getResponse().setComplete();
        }).block(TIMEOUT);

        assertNotNull(requestId.get());
        assertNotEquals("", requestId.get());
        assertEquals(VALID_TRACEPARENT.substring(3, 35),
                forwardedTraceId.get());
        assertTrue(forwardedTrace.get().matches(
                "00-4bf92f3577b34da6a3ce929d0e0e4736-[0-9a-f]{16}-03"));
        assertNotEquals(VALID_TRACEPARENT, forwardedTrace.get());
        assertEquals(requestId.get(), exchange.getResponse().getHeaders()
                .getFirst(GatewayMetadataFilter.REQUEST_ID));
        assertEquals("pix-service", exchange.getResponse().getHeaders()
                .getFirst(GatewayMetadataFilter.GATEWAY_ROUTE));
        assertEquals(forwardedTrace.get(), exchange.getResponse().getHeaders()
                .getFirst(GatewayMetadataFilter.TRACEPARENT));
        assertEquals("no-store", exchange.getResponse().getHeaders()
                .getFirst("Cache-Control"));
        assertEquals("DENY", exchange.getResponse().getHeaders()
                .getFirst("X-Frame-Options"));
        assertTrue(exchange.getResponse().getHeaders()
                .containsKey(GatewayMetadataFilter.GATEWAY_DURATION));
        assertEquals(1, metrics.snapshot().route("pix-service").successCount());
    }

    @Test
    void substituiTraceparentInvalidoEAplicaMetadadosEmRotaSemCorrespondencia() {
        GatewayMetadataFilter filter = new GatewayMetadataFilter(
                new GatewayMetadataFilter.GatewayRequestMetrics(4),
                java.time.Clock.fixed(
                        Instant.parse("2026-12-07T10:15:30Z"),
                        ZoneOffset.UTC));
        MockServerWebExchange exchange = exchangeWithTrace(
                "00-00000000000000000000000000000000-0000000000000000-01");
        AtomicReference<String> newTrace = new AtomicReference<>();

        filter.filter(exchange, forwarded -> {
            newTrace.set(forwarded.getRequest().getHeaders()
                    .getFirst(GatewayMetadataFilter.TRACEPARENT));
            forwarded.getResponse().setStatusCode(HttpStatus.OK);
            return forwarded.getResponse().setComplete();
        }).block(TIMEOUT);

        assertTrue(newTrace.get().matches(
                "00-[0-9a-f]{32}-[0-9a-f]{16}-01"));
        assertEquals("2026-12-07T10:15:30Z",
                exchange.getResponse().getHeaders()
                        .getFirst(GatewayMetadataFilter.GATEWAY_TIMESTAMP));
        assertEquals("_unmatched", exchange.getResponse().getHeaders()
                .getFirst(GatewayMetadataFilter.GATEWAY_ROUTE));
        assertFalse(exchange.getResponse().getHeaders()
                .containsKey("Cache-Control"));
    }

    @Test
    void naoArmazenaFeedMobileComHistoricoDeDevolucoes() {
        GatewayMetadataFilter.GatewayRequestMetrics metrics =
                new GatewayMetadataFilter.GatewayRequestMetrics(4);
        GatewayMetadataFilter filter = new GatewayMetadataFilter(
                metrics);
        MockServerWebExchange exchange = exchangeWithTrace(null);
        exchange.getAttributes().put(
                ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR,
                route("mobile-bff"));

        filter.filter(exchange, forwarded -> {
            forwarded.getResponse().setStatusCode(HttpStatus.OK);
            return forwarded.getResponse().setComplete();
        }).block(TIMEOUT);

        assertEquals(
                "no-store",
                exchange.getResponse().getHeaders().getFirst("Cache-Control"));
        assertEquals(
                "no-cache",
                exchange.getResponse().getHeaders().getFirst("Pragma"));
        assertEquals(
                1,
                metrics.snapshotFor("mobile-bff").successCount());
    }

    @Test
    void agregaResultadosESeparaFalhasErrosECancelamentos() {
        GatewayMetadataFilter.GatewayRequestMetrics metrics =
                new GatewayMetadataFilter.GatewayRequestMetrics(4);
        metrics.record("pix-service", 201, 1_000_000, SignalType.ON_COMPLETE);
        metrics.record("pix-service", 503, 2_000_000, SignalType.ON_COMPLETE);
        metrics.record("pix-service", 0, 3_000_000, SignalType.ON_ERROR);
        metrics.record("pix-service", 0, 4_000_000, SignalType.CANCEL);

        GatewayMetadataFilter.RouteMetricsSnapshot route =
                metrics.snapshotFor("pix-service");
        assertEquals(4, route.requestCount());
        assertEquals(1, route.successCount());
        assertEquals(2, route.failureCount());
        assertEquals(1, route.errorCount());
        assertEquals(1, route.cancellationCount());
        assertEquals(10_000_000, route.totalDurationNanos());
        assertTrue(route.hasFailures());
        assertEquals(2.5, route.averageDurationMillis());
        assertEquals(4, metrics.snapshot().requestCount());
    }

    @Test
    void limitaRotasEContabilizaVolumeConcorrente() {
        int requestCount = 30_000;
        GatewayMetadataFilter.GatewayRequestMetrics metrics =
                new GatewayMetadataFilter.GatewayRequestMetrics(4);

        IntStream.range(0, requestCount).parallel().forEach(index ->
                metrics.record(
                        "route-" + index,
                        200,
                        index,
                        SignalType.ON_COMPLETE));

        GatewayMetadataFilter.MetricsSnapshot snapshot = metrics.snapshot();
        assertEquals(requestCount, snapshot.requestCount());
        assertEquals(requestCount, snapshot.successCount());
        assertEquals(4, metrics.maximumRouteEntries());
        assertEquals(5, snapshot.routes().size());
        assertTrue(snapshot.route("_unmatched").requestCount()
                >= requestCount - 4);
        assertTrue(snapshot.route("_unmatched").requestCount() > 0);
    }

    private MockServerWebExchange exchangeWithTrace(String traceparent) {
        return MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/pix/transfers")
                        .header(GatewayMetadataFilter.TRACEPARENT, traceparent)
                        .build());
    }

    private Route route(String routeId) {
        return Route.async()
                .id(routeId)
                .uri("http://gateway.test")
                .predicate(exchange -> true)
                .build();
    }

}

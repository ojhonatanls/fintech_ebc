// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

import reactor.core.publisher.Mono;

class GatewayIdempotencyFilterTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final String VALID_KEY =
            "4b9f4f3a-3bd0-4ec2-b33e-88c820d74591";
    private static final String UPPERCASE_KEY =
            "4B9F4F3A-3BD0-4EC2-B33E-88C820D74591";
    private static final String LEDGER_TRANSFER_PATH =
            "/api/ledger/transferencias";
    private static final String LEDGER_PIX_TRANSFER_PATH =
            "/api/ledger/pix/transferencias";
    private static final String PIX_TRANSFER_PATH =
            "/api/pix/transferencias";
    private static final String PIX_REFUND_PATH =
            "/api/pix/devolucoes";

    @Test
    void forwardsCanonicalUuidForLedgerTransfer() {
        GatewayIdempotencyFilter.GatewayIdempotencyMetrics metrics =
                new GatewayIdempotencyFilter.GatewayIdempotencyMetrics(4);
        GatewayIdempotencyFilter filter =
                new GatewayIdempotencyFilter(metrics);
        MockServerWebExchange exchange = exchange(
                "ledger-service",
                HttpMethod.POST,
                LEDGER_TRANSFER_PATH,
                VALID_KEY);
        AtomicInteger forwarded = new AtomicInteger();

        filter.filter(exchange, request -> {
            forwarded.incrementAndGet();
            assertEquals(
                    VALID_KEY,
                    request.getRequest().getHeaders().getFirst(
                            GatewayIdempotencyFilter.IDEMPOTENCY_KEY));
            request.getResponse().setStatusCode(HttpStatus.OK);
            return request.getResponse().setComplete();
        }).block(TIMEOUT);

        assertEquals(1, forwarded.get());
        assertEquals(HttpStatus.OK, exchange.getResponse().getStatusCode());
        assertEquals(1, metrics.snapshot().acceptedCount());
        assertEquals(1, metrics.snapshot().route("ledger-transfer").acceptedCount());
    }

    @Test
    void normalizesUppercaseUuidBeforeDownstreamUuidBinding() {
        GatewayIdempotencyFilter filter = new GatewayIdempotencyFilter();
        MockServerWebExchange exchange = exchange(
                "ledger-service",
                HttpMethod.POST,
                LEDGER_TRANSFER_PATH,
                UPPERCASE_KEY);

        filter.filter(exchange, request -> {
            assertEquals(
                    VALID_KEY,
                    request.getRequest().getHeaders().getFirst(
                            GatewayIdempotencyFilter.IDEMPOTENCY_KEY));
            return Mono.empty();
        }).block(TIMEOUT);
    }

    @Test
    void validatesLedgerPixTransferRouteAgainstSameControllerContract() {
        GatewayIdempotencyFilter filter = new GatewayIdempotencyFilter();
        MockServerWebExchange exchange = exchange(
                "ledger-service",
                HttpMethod.POST,
                LEDGER_PIX_TRANSFER_PATH,
                VALID_KEY);
        AtomicInteger forwarded = new AtomicInteger();

        filter.filter(exchange, request -> {
            forwarded.incrementAndGet();
            assertEquals(
                    LEDGER_PIX_TRANSFER_PATH,
                    request.getRequest().getURI().getRawPath());
            return Mono.empty();
        }).block(TIMEOUT);

        assertEquals(1, forwarded.get());
    }

    @Test
    void forwardsCanonicalUuidForPixDomainTransfer() {
        GatewayIdempotencyFilter.GatewayIdempotencyMetrics metrics =
                new GatewayIdempotencyFilter.GatewayIdempotencyMetrics(4);
        GatewayIdempotencyFilter filter =
                new GatewayIdempotencyFilter(metrics);
        MockServerWebExchange exchange = exchange(
                GatewayIdempotencyFilter.PIX_ROUTE,
                HttpMethod.POST,
                PIX_TRANSFER_PATH,
                UPPERCASE_KEY);
        AtomicInteger forwarded = new AtomicInteger();

        filter.filter(exchange, request -> {
            forwarded.incrementAndGet();
            assertEquals(
                    VALID_KEY,
                    request.getRequest().getHeaders().getFirst(
                            GatewayIdempotencyFilter.IDEMPOTENCY_KEY));
            return Mono.empty();
        }).block(TIMEOUT);

        assertEquals(1, forwarded.get());
        assertEquals(1, metrics.snapshot().route("pix-transfer").acceptedCount());
    }

    @Test
    void forwardsCanonicalUuidForPixRefund() {
        GatewayIdempotencyFilter.GatewayIdempotencyMetrics metrics =
                new GatewayIdempotencyFilter.GatewayIdempotencyMetrics(4);
        GatewayIdempotencyFilter filter =
                new GatewayIdempotencyFilter(metrics);
        MockServerWebExchange exchange = exchange(
                GatewayIdempotencyFilter.PIX_ROUTE,
                HttpMethod.POST,
                PIX_REFUND_PATH,
                UPPERCASE_KEY);
        AtomicInteger forwarded = new AtomicInteger();

        filter.filter(exchange, request -> {
            forwarded.incrementAndGet();
            assertEquals(
                    VALID_KEY,
                    request.getRequest().getHeaders().getFirst(
                            GatewayIdempotencyFilter.IDEMPOTENCY_KEY));
            return Mono.empty();
        }).block(TIMEOUT);

        assertEquals(1, forwarded.get());
        assertEquals(1, metrics.snapshot().route("pix-refund").acceptedCount());
    }

    @Test
    void pixDomainTransferSemChaveNaoChegaAoServico() {
        GatewayIdempotencyFilter.GatewayIdempotencyMetrics metrics =
                new GatewayIdempotencyFilter.GatewayIdempotencyMetrics(4);
        GatewayIdempotencyFilter filter =
                new GatewayIdempotencyFilter(metrics);
        MockServerWebExchange exchange = exchange(
                GatewayIdempotencyFilter.PIX_ROUTE,
                HttpMethod.POST,
                PIX_TRANSFER_PATH,
                null);
        AtomicInteger forwarded = new AtomicInteger();

        filter.filter(exchange, ignored -> {
            forwarded.incrementAndGet();
            return Mono.empty();
        }).block(TIMEOUT);

        assertEquals(0, forwarded.get());
        assertEquals(HttpStatus.BAD_REQUEST, exchange.getResponse().getStatusCode());
        assertEquals(1, metrics.snapshot().route("pix-transfer").missingCount());
    }

    @Test
    void missingKeyFailsAtGatewayWithoutForwarding() {
        GatewayIdempotencyFilter.GatewayIdempotencyMetrics metrics =
                new GatewayIdempotencyFilter.GatewayIdempotencyMetrics(4);
        GatewayIdempotencyFilter filter =
                new GatewayIdempotencyFilter(metrics);
        MockServerWebExchange exchange = exchange(
                "ledger-service",
                HttpMethod.POST,
                LEDGER_TRANSFER_PATH,
                null);
        AtomicInteger forwarded = new AtomicInteger();

        filter.filter(exchange, ignored -> {
            forwarded.incrementAndGet();
            return Mono.empty();
        }).block(TIMEOUT);

        assertEquals(0, forwarded.get());
        assertEquals(HttpStatus.BAD_REQUEST, exchange.getResponse().getStatusCode());
        assertEquals(1, metrics.snapshot().missingCount());
    }

    @Test
    void rejectsMalformedKeyWithoutEchoingSubmittedValue() {
        GatewayIdempotencyFilter.GatewayIdempotencyMetrics metrics =
                new GatewayIdempotencyFilter.GatewayIdempotencyMetrics(4);
        GatewayIdempotencyFilter filter =
                new GatewayIdempotencyFilter(metrics);
        String invalidValue = "private-customer-value";
        MockServerWebExchange exchange = exchange(
                "ledger-service",
                HttpMethod.POST,
                LEDGER_TRANSFER_PATH,
                invalidValue);
        AtomicInteger forwarded = new AtomicInteger();

        filter.filter(exchange, ignored -> {
            forwarded.incrementAndGet();
            return Mono.empty();
        }).block(TIMEOUT);

        assertEquals(0, forwarded.get());
        assertEquals(HttpStatus.BAD_REQUEST, exchange.getResponse().getStatusCode());
        assertFalse(exchange.getResponse().getHeaders()
                .containsKey(GatewayIdempotencyFilter.IDEMPOTENCY_KEY));
        assertEquals(1, metrics.snapshot().malformedCount());
    }

    @Test
    void rejectsNilUuidBecauseItIsNotAUsableIdempotencyKey() {
        GatewayIdempotencyFilter.GatewayIdempotencyMetrics metrics =
                new GatewayIdempotencyFilter.GatewayIdempotencyMetrics(4);
        GatewayIdempotencyFilter filter =
                new GatewayIdempotencyFilter(metrics);
        MockServerWebExchange exchange = exchange(
                "ledger-service",
                HttpMethod.POST,
                LEDGER_TRANSFER_PATH,
                "00000000-0000-0000-0000-000000000000");

        filter.filter(exchange, ignored -> Mono.empty()).block(TIMEOUT);

        assertEquals(HttpStatus.BAD_REQUEST, exchange.getResponse().getStatusCode());
        assertEquals(1, metrics.snapshot().malformedCount());
    }

    @Test
    void rejectsNonCanonicalUuidGroupsAndWhitespace() {
        for (String invalid : new String[] {
                "4b9f4f3a-3bd0-4ec2-b33e88c820d74591",
                "4b9f4f3a-3bd0-4ec2-b33e-88c820d7459z",
                " 4b9f4f3a-3bd0-4ec2-b33e-88c820d74591",
                "4b9f4f3a-3bd0-4ec2-b33e-88c820d74591 "
        }) {
            GatewayIdempotencyFilter filter = new GatewayIdempotencyFilter();
            MockServerWebExchange exchange = exchange(
                    "ledger-service",
                    HttpMethod.POST,
                    LEDGER_TRANSFER_PATH,
                    invalid);
            AtomicInteger forwarded = new AtomicInteger();

            filter.filter(exchange, ignored -> {
                forwarded.incrementAndGet();
                return Mono.empty();
            }).block(TIMEOUT);

            assertEquals(0, forwarded.get(), invalid);
            assertEquals(
                    HttpStatus.BAD_REQUEST,
                    exchange.getResponse().getStatusCode(),
                    invalid);
        }
    }

    @Test
    void rejectsRepeatedIdempotencyHeaderValues() {
        GatewayIdempotencyFilter.GatewayIdempotencyMetrics metrics =
                new GatewayIdempotencyFilter.GatewayIdempotencyMetrics(4);
        GatewayIdempotencyFilter filter =
                new GatewayIdempotencyFilter(metrics);
        MockServerWebExchange exchange = exchangeWithValues(
                "ledger-service",
                LEDGER_TRANSFER_PATH,
                VALID_KEY,
                VALID_KEY);
        AtomicInteger forwarded = new AtomicInteger();

        filter.filter(exchange, ignored -> {
            forwarded.incrementAndGet();
            return Mono.empty();
        }).block(TIMEOUT);

        assertEquals(0, forwarded.get());
        assertEquals(HttpStatus.BAD_REQUEST, exchange.getResponse().getStatusCode());
        assertEquals(1, metrics.snapshot().duplicateCount());
    }

    @Test
    void rejectsConflictingRepeatedValues() {
        GatewayIdempotencyFilter filter = new GatewayIdempotencyFilter();
        MockServerWebExchange exchange = exchangeWithValues(
                "ledger-service",
                LEDGER_TRANSFER_PATH,
                VALID_KEY,
                "687e6ca0-526e-49c7-8b84-e3f869dc6aa1");
        AtomicInteger forwarded = new AtomicInteger();

        filter.filter(exchange, ignored -> {
            forwarded.incrementAndGet();
            return Mono.empty();
        }).block(TIMEOUT);

        assertEquals(0, forwarded.get());
        assertEquals(HttpStatus.BAD_REQUEST, exchange.getResponse().getStatusCode());
    }

    @Test
    void doesNotRequireKeyForReadRequests() {
        assertPassesUnprotected("ledger-service", HttpMethod.GET, LEDGER_TRANSFER_PATH);
        assertPassesUnprotected(
                "ledger-service",
                HttpMethod.HEAD,
                LEDGER_PIX_TRANSFER_PATH);
        assertPassesUnprotected(
                GatewayIdempotencyFilter.PIX_ROUTE,
                HttpMethod.GET,
                PIX_TRANSFER_PATH);
    }

    @Test
    void doesNotRequireKeyForOtherRoutesOrPaths() {
        assertPassesUnprotected(
                GatewayIdempotencyFilter.PIX_ROUTE,
                HttpMethod.POST,
                "/api/pix/chaves");
        assertPassesUnprotected(
                "credit-service",
                HttpMethod.POST,
                "/api/credit/transferencias");
        assertPassesUnprotected(
                "ledger-service",
                HttpMethod.POST,
                "/api/ledger/accounts");
        assertPassesUnprotected(
                "ledger-service",
                HttpMethod.POST,
                "/api/ledger/transferencias/PIX-1");
        assertPassesUnprotected(
                "ledger-service",
                HttpMethod.PATCH,
                LEDGER_TRANSFER_PATH);
    }

    @Test
    void unmatchedRouteAndNullMethodPassThrough() {
        GatewayIdempotencyFilter filter = new GatewayIdempotencyFilter();
        MockServerWebExchange noRoute = MockServerWebExchange.from(
                MockServerHttpRequest.post(LEDGER_TRANSFER_PATH).build());
        AtomicInteger forwarded = new AtomicInteger();

        filter.filter(noRoute, ignored -> {
            forwarded.incrementAndGet();
            return Mono.empty();
        }).block(TIMEOUT);

        assertEquals(1, forwarded.get());
        assertTrue(noRoute.getResponse().getStatusCode() == null);
        assertEquals(-80, filter.getOrder());
    }

    @Test
    void metricsSeparateAcceptedAndRejectedValidationOutcomes() {
        GatewayIdempotencyFilter.GatewayIdempotencyMetrics metrics =
                new GatewayIdempotencyFilter.GatewayIdempotencyMetrics(4);
        metrics.record(
                "ledger-transfer",
                GatewayIdempotencyFilter.ValidationOutcome.ACCEPTED);
        metrics.record(
                "ledger-transfer",
                GatewayIdempotencyFilter.ValidationOutcome.MISSING);
        metrics.record(
                "ledger-transfer",
                GatewayIdempotencyFilter.ValidationOutcome.DUPLICATE);
        metrics.record(
                "ledger-transfer",
                GatewayIdempotencyFilter.ValidationOutcome.MALFORMED);

        GatewayIdempotencyFilter.IdempotencySnapshot snapshot =
                metrics.snapshot();

        assertEquals(4, snapshot.requestCount());
        assertEquals(1, snapshot.acceptedCount());
        assertEquals(3, snapshot.rejectedCount());
        assertEquals(1, snapshot.missingCount());
        assertEquals(1, snapshot.duplicateCount());
        assertEquals(1, snapshot.malformedCount());
        assertEquals(4, snapshot.route("ledger-transfer").requestCount());
        assertThrows(
                NullPointerException.class,
                () -> metrics.record(
                        "ledger-transfer",
                        null));
    }

    @Test
    void metricsBoundRouteCardinalityAndExposeOverflowBucket() {
        int maximumRoutes = 8;
        int requests = 30_000;
        GatewayIdempotencyFilter.GatewayIdempotencyMetrics metrics =
                new GatewayIdempotencyFilter.GatewayIdempotencyMetrics(
                        maximumRoutes);

        IntStream.range(0, requests).parallel().forEach(index ->
                metrics.record(
                        "route-" + index,
                        index % 4 == 0
                                ? GatewayIdempotencyFilter.ValidationOutcome.MISSING
                                : GatewayIdempotencyFilter.ValidationOutcome.ACCEPTED));

        GatewayIdempotencyFilter.IdempotencySnapshot snapshot =
                metrics.snapshot();

        assertEquals(requests, snapshot.requestCount());
        assertEquals(requests, snapshot.acceptedCount() + snapshot.rejectedCount());
        assertEquals(maximumRoutes, metrics.maximumRouteEntries());
        assertEquals(maximumRoutes + 1, snapshot.routes().size());
        assertTrue(snapshot.route("_overflow").requestCount() > 0);
        assertEquals(requests, snapshot.routes().values().stream()
                .mapToLong(
                        GatewayIdempotencyFilter.IdempotencyRouteSnapshot::requestCount)
                .sum());
        assertThrows(
                UnsupportedOperationException.class,
                () -> snapshot.routes().put(
                        "injected",
                        GatewayIdempotencyFilter.IdempotencyRouteSnapshot.empty()));
    }

    @Test
    void metricsRejectNonPositiveCardinalityLimits() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new GatewayIdempotencyFilter.GatewayIdempotencyMetrics(0));
        assertThrows(
                IllegalArgumentException.class,
                () -> new GatewayIdempotencyFilter.GatewayIdempotencyMetrics(-1));
    }

    @Test
    void metricsTreatBlankRouteAsOverflowBucket() {
        GatewayIdempotencyFilter.GatewayIdempotencyMetrics metrics =
                new GatewayIdempotencyFilter.GatewayIdempotencyMetrics(1);

        metrics.record(
                " ",
                GatewayIdempotencyFilter.ValidationOutcome.MALFORMED);
        metrics.record(
                null,
                GatewayIdempotencyFilter.ValidationOutcome.DUPLICATE);

        assertEquals(2, metrics.snapshot().requestCount());
        assertEquals(2, metrics.snapshot().route("_overflow").requestCount());
    }

    @Test
    void snapshotsAreImmutableAndExposeMachineReadableValues() {
        GatewayIdempotencyFilter.GatewayIdempotencyMetrics metrics =
                new GatewayIdempotencyFilter.GatewayIdempotencyMetrics(2);
        metrics.record(
                "ledger-transfer",
                GatewayIdempotencyFilter.ValidationOutcome.ACCEPTED);
        metrics.record(
                "ledger-transfer",
                GatewayIdempotencyFilter.ValidationOutcome.MISSING);

        GatewayIdempotencyFilter.IdempotencySnapshot snapshot =
                metrics.snapshot();
        Map<String, Object> values = snapshot.asMap();

        assertEquals(2L, values.get("requestCount"));
        assertEquals(1L, values.get("acceptedCount"));
        assertEquals(1L, values.get("rejectedCount"));
        assertTrue(values.containsKey("routes"));
        assertThrows(
                UnsupportedOperationException.class,
                () -> values.put("acceptedCount", 100L));
        assertThrows(
                UnsupportedOperationException.class,
                () -> snapshot.route("ledger-transfer").asMap()
                        .put("acceptedCount", 100L));
        assertNotNull(snapshot.total());
    }

    @Test
    void emptyRouteSnapshotReportsZeroCounters() {
        GatewayIdempotencyFilter.GatewayIdempotencyMetrics metrics =
                new GatewayIdempotencyFilter.GatewayIdempotencyMetrics(2);

        GatewayIdempotencyFilter.IdempotencyRouteSnapshot empty =
                metrics.snapshotFor("unseen-route");

        assertEquals(0, empty.requestCount());
        assertEquals(0, empty.acceptedCount());
        assertEquals(0, empty.rejectedCount());
        assertEquals(0, empty.missingCount());
        assertEquals(0, empty.duplicateCount());
        assertEquals(0, empty.malformedCount());
    }

    private void assertPassesUnprotected(
            String routeId,
            HttpMethod method,
            String path) {
        GatewayIdempotencyFilter.GatewayIdempotencyMetrics metrics =
                new GatewayIdempotencyFilter.GatewayIdempotencyMetrics(4);
        GatewayIdempotencyFilter filter =
                new GatewayIdempotencyFilter(metrics);
        MockServerWebExchange exchange = exchange(
                routeId,
                method,
                path,
                null);
        AtomicInteger forwarded = new AtomicInteger();

        filter.filter(exchange, request -> {
            forwarded.incrementAndGet();
            return Mono.empty();
        }).block(TIMEOUT);

        assertEquals(1, forwarded.get(), routeId + ":" + method + ":" + path);
        assertEquals(0, metrics.snapshot().requestCount());
    }

    private MockServerWebExchange exchange(
            String routeId,
            HttpMethod method,
            String path,
            String idempotencyKey) {
        var builder = MockServerHttpRequest.method(method, path);
        if (idempotencyKey != null) {
            builder.header(
                    GatewayIdempotencyFilter.IDEMPOTENCY_KEY,
                    idempotencyKey);
        }
        MockServerWebExchange exchange =
                MockServerWebExchange.from(builder.build());
        exchange.getAttributes().put(
                ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR,
                Route.async()
                        .id(routeId)
                        .uri("http://gateway.test")
                        .predicate(ignored -> true)
                        .build());
        return exchange;
    }

    private MockServerWebExchange exchangeWithValues(
            String routeId,
            String path,
            String firstValue,
            String secondValue) {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post(path)
                        .header(
                                GatewayIdempotencyFilter.IDEMPOTENCY_KEY,
                                firstValue,
                                secondValue)
                        .build());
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

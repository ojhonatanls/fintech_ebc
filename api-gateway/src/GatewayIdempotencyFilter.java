// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.gateway;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.regex.Pattern;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.server.ServerWebExchange;

import reactor.core.publisher.Mono;

public final class GatewayIdempotencyFilter implements GlobalFilter, Ordered {

    public static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    public static final String LEDGER_ROUTE = "ledger-service";
    public static final String PIX_ROUTE = "pix-service";
    private static final String OVERFLOW_ROUTE = "_overflow";
    private static final int FILTER_ORDER = -80;
    private static final int DEFAULT_MAXIMUM_ROUTE_ENTRIES = 128;
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-"
                    + "[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Map<String, String> PROTECTED_PATHS = Map.of(
            "/api/ledger/transferencias", "ledger-transfer",
            "/api/ledger/pix/transferencias", "ledger-pix-transfer");
    private static final Map<String, String> PIX_PROTECTED_PATHS = Map.of(
            "/api/pix/transferencias", "pix-transfer",
            "/api/pix/devolucoes", "pix-refund");

    private final GatewayIdempotencyMetrics metrics;

    public GatewayIdempotencyFilter() {
        this(new GatewayIdempotencyMetrics(DEFAULT_MAXIMUM_ROUTE_ENTRIES));
    }

    public GatewayIdempotencyFilter(GatewayIdempotencyMetrics metrics) {
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    @Override
    public int getOrder() {
        return FILTER_ORDER;
    }

    @Override
    public Mono<Void> filter(
            ServerWebExchange exchange,
            GatewayFilterChain chain) {
        Objects.requireNonNull(exchange, "exchange");
        Objects.requireNonNull(chain, "chain");
        String routeId = routeId(exchange);
        String policyRoute = protectedRoute(
                routeId,
                exchange.getRequest().getMethod(),
                exchange.getRequest().getURI().getRawPath());
        if (policyRoute == null) {
            return chain.filter(exchange);
        }

        KeyValidation validation = validate(
                exchange.getRequest().getHeaders().get(IDEMPOTENCY_KEY));
        metrics.record(policyRoute, validation.outcome());
        if (!validation.accepted()) {
            exchange.getResponse().setStatusCode(HttpStatus.BAD_REQUEST);
            return exchange.getResponse().setComplete();
        }

        ServerHttpRequest normalizedRequest = exchange.getRequest()
                .mutate()
                .headers(headers -> headers.set(
                        IDEMPOTENCY_KEY,
                        validation.canonicalKey()))
                .build();
        return chain.filter(exchange.mutate()
                .request(normalizedRequest)
                .build());
    }

    private String routeId(ServerWebExchange exchange) {
        Route route = exchange.getAttribute(
                ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
        return route == null ? null : route.getId();
    }

    private String protectedRoute(
            String routeId,
            HttpMethod method,
            String rawPath) {
        if (method != HttpMethod.POST || rawPath == null) {
            return null;
        }
        if (LEDGER_ROUTE.equals(routeId)) {
            return PROTECTED_PATHS.get(rawPath);
        }
        if (PIX_ROUTE.equals(routeId)) {
            return PIX_PROTECTED_PATHS.get(rawPath);
        }
        return null;
    }

    private KeyValidation validate(java.util.List<String> values) {
        if (values == null || values.isEmpty()) {
            return KeyValidation.rejected(ValidationOutcome.MISSING);
        }
        if (values.size() != 1) {
            return KeyValidation.rejected(ValidationOutcome.DUPLICATE);
        }
        String value = values.get(0);
        if (value == null
                || value.length() != 36
                || !UUID_PATTERN.matcher(value).matches()) {
            return KeyValidation.rejected(ValidationOutcome.MALFORMED);
        }
        try {
            UUID parsed = UUID.fromString(value);
            String canonical = parsed.toString();
            if (parsed.getMostSignificantBits() == 0L
                    && parsed.getLeastSignificantBits() == 0L) {
                return KeyValidation.rejected(ValidationOutcome.MALFORMED);
            }
            return KeyValidation.accepted(canonical);
        } catch (IllegalArgumentException exception) {
            return KeyValidation.rejected(ValidationOutcome.MALFORMED);
        }
    }

    public enum ValidationOutcome {
        ACCEPTED,
        MISSING,
        DUPLICATE,
        MALFORMED
    }

    private record KeyValidation(
            ValidationOutcome outcome,
            String canonicalKey) {

        private KeyValidation {
            Objects.requireNonNull(outcome, "outcome");
            if ((outcome == ValidationOutcome.ACCEPTED)
                    != (canonicalKey != null)) {
                throw new IllegalArgumentException(
                        "accepted key outcome and canonical value must agree");
            }
        }

        private static KeyValidation accepted(String canonicalKey) {
            return new KeyValidation(ValidationOutcome.ACCEPTED, canonicalKey);
        }

        private static KeyValidation rejected(ValidationOutcome outcome) {
            if (outcome == ValidationOutcome.ACCEPTED) {
                throw new IllegalArgumentException(
                        "accepted outcome requires a canonical key");
            }
            return new KeyValidation(outcome, null);
        }

        private boolean accepted() {
            return outcome == ValidationOutcome.ACCEPTED;
        }
    }

    public static final class GatewayIdempotencyMetrics {

        private final int maximumRouteEntries;
        private final Map<String, OutcomeCounters> routes =
                new ConcurrentHashMap<>();
        private final Object routeLock = new Object();
        private final OutcomeCounters overflow = new OutcomeCounters();
        private final OutcomeCounters total = new OutcomeCounters();

        public GatewayIdempotencyMetrics(int maximumRouteEntries) {
            if (maximumRouteEntries < 1) {
                throw new IllegalArgumentException(
                        "maximumRouteEntries must be positive");
            }
            this.maximumRouteEntries = maximumRouteEntries;
        }

        public void record(String routeId, ValidationOutcome outcome) {
            String normalizedRoute = normalizeRoute(routeId);
            ValidationOutcome normalizedOutcome = Objects.requireNonNull(
                    outcome,
                    "outcome");
            countersFor(normalizedRoute).record(normalizedOutcome);
            total.record(normalizedOutcome);
        }

        public IdempotencySnapshot snapshot() {
            Map<String, IdempotencyRouteSnapshot> snapshot = new TreeMap<>();
            routes.forEach((routeId, counters) ->
                    snapshot.put(routeId, counters.snapshot()));
            if (overflow.total() > 0) {
                snapshot.put(OVERFLOW_ROUTE, overflow.snapshot());
            }
            return new IdempotencySnapshot(
                    total.snapshot(),
                    snapshot,
                    maximumRouteEntries);
        }

        public IdempotencyRouteSnapshot snapshotFor(String routeId) {
            String normalizedRoute = normalizeRoute(routeId);
            OutcomeCounters counters = routes.get(normalizedRoute);
            if (counters != null) {
                return counters.snapshot();
            }
            return normalizedRoute.equals(OVERFLOW_ROUTE)
                    ? overflow.snapshot()
                    : IdempotencyRouteSnapshot.empty();
        }

        public int maximumRouteEntries() {
            return maximumRouteEntries;
        }

        private OutcomeCounters countersFor(String routeId) {
            OutcomeCounters existing = routes.get(routeId);
            if (existing != null) {
                return existing;
            }
            synchronized (routeLock) {
                existing = routes.get(routeId);
                if (existing != null) {
                    return existing;
                }
                if (routes.size() >= maximumRouteEntries) {
                    return overflow;
                }
                OutcomeCounters created = new OutcomeCounters();
                routes.put(routeId, created);
                return created;
            }
        }

        private String normalizeRoute(String routeId) {
            if (routeId == null || routeId.isBlank()) {
                return OVERFLOW_ROUTE;
            }
            return routeId.trim();
        }
    }

    public static final class IdempotencySnapshot {

        private final IdempotencyRouteSnapshot total;
        private final Map<String, IdempotencyRouteSnapshot> routes;
        private final int maximumRouteEntries;

        private IdempotencySnapshot(
                IdempotencyRouteSnapshot total,
                Map<String, IdempotencyRouteSnapshot> routes,
                int maximumRouteEntries) {
            this.total = Objects.requireNonNull(total, "total");
            this.routes = Collections.unmodifiableMap(
                    new LinkedHashMap<>(routes));
            this.maximumRouteEntries = maximumRouteEntries;
        }

        public IdempotencyRouteSnapshot total() {
            return total;
        }

        public Map<String, IdempotencyRouteSnapshot> routes() {
            return routes;
        }

        public long acceptedCount() {
            return total.acceptedCount();
        }

        public long rejectedCount() {
            return total.rejectedCount();
        }

        public long missingCount() {
            return total.missingCount();
        }

        public long duplicateCount() {
            return total.duplicateCount();
        }

        public long malformedCount() {
            return total.malformedCount();
        }

        public long requestCount() {
            return total.requestCount();
        }

        public int maximumRouteEntries() {
            return maximumRouteEntries;
        }

        public IdempotencyRouteSnapshot route(String routeId) {
            return routes.getOrDefault(
                    routeId,
                    IdempotencyRouteSnapshot.empty());
        }

        public Map<String, Object> asMap() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("requestCount", requestCount());
            result.put("acceptedCount", acceptedCount());
            result.put("rejectedCount", rejectedCount());
            result.put("missingCount", missingCount());
            result.put("duplicateCount", duplicateCount());
            result.put("malformedCount", malformedCount());
            result.put("maximumRouteEntries", maximumRouteEntries);
            Map<String, Object> routeValues = new LinkedHashMap<>();
            routes.forEach((routeId, snapshot) ->
                    routeValues.put(routeId, snapshot.asMap()));
            result.put(
                    "routes",
                    Collections.unmodifiableMap(routeValues));
            return Collections.unmodifiableMap(result);
        }
    }

    public static final class IdempotencyRouteSnapshot {

        private final long acceptedCount;
        private final long missingCount;
        private final long duplicateCount;
        private final long malformedCount;

        private IdempotencyRouteSnapshot(
                long acceptedCount,
                long missingCount,
                long duplicateCount,
                long malformedCount) {
            this.acceptedCount = acceptedCount;
            this.missingCount = missingCount;
            this.duplicateCount = duplicateCount;
            this.malformedCount = malformedCount;
        }

        public static IdempotencyRouteSnapshot empty() {
            return new IdempotencyRouteSnapshot(0, 0, 0, 0);
        }

        public long acceptedCount() {
            return acceptedCount;
        }

        public long missingCount() {
            return missingCount;
        }

        public long duplicateCount() {
            return duplicateCount;
        }

        public long malformedCount() {
            return malformedCount;
        }

        public long rejectedCount() {
            return missingCount + duplicateCount + malformedCount;
        }

        public long requestCount() {
            return acceptedCount + rejectedCount();
        }

        public Map<String, Long> asMap() {
            Map<String, Long> result = new LinkedHashMap<>();
            result.put("requestCount", requestCount());
            result.put("acceptedCount", acceptedCount);
            result.put("rejectedCount", rejectedCount());
            result.put("missingCount", missingCount);
            result.put("duplicateCount", duplicateCount);
            result.put("malformedCount", malformedCount);
            return Collections.unmodifiableMap(result);
        }
    }

    private static final class OutcomeCounters {

        private final LongAdder accepted = new LongAdder();
        private final LongAdder missing = new LongAdder();
        private final LongAdder duplicate = new LongAdder();
        private final LongAdder malformed = new LongAdder();

        private void record(ValidationOutcome outcome) {
            switch (outcome) {
                case ACCEPTED -> accepted.increment();
                case MISSING -> missing.increment();
                case DUPLICATE -> duplicate.increment();
                case MALFORMED -> malformed.increment();
            }
        }

        private long total() {
            return accepted.sum()
                    + missing.sum()
                    + duplicate.sum()
                    + malformed.sum();
        }

        private IdempotencyRouteSnapshot snapshot() {
            return new IdempotencyRouteSnapshot(
                    accepted.sum(),
                    missing.sum(),
                    duplicate.sum(),
                    malformed.sum());
        }
    }
}

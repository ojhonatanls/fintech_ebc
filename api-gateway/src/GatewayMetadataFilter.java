// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.gateway;

import java.time.Clock;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.server.ServerWebExchange;

import reactor.core.publisher.Mono;
import reactor.core.publisher.SignalType;

public final class GatewayMetadataFilter implements GlobalFilter, Ordered {

    public static final String REQUEST_ID = "X-Request-ID";
    public static final String GATEWAY_TIMESTAMP = "X-Gateway-Timestamp";
    public static final String GATEWAY_ROUTE = "X-Gateway-Route";
    public static final String GATEWAY_DURATION = "X-Gateway-Duration-Millis";
    public static final String TRACEPARENT = "traceparent";
    public static final String TRACE_ID = "X-Trace-ID";
    public static final String SPAN_ID = "X-Span-ID";

    private static final String UNMATCHED_ROUTE = "_unmatched";
    private static final Pattern TRACE_PARENT_PATTERN =
            Pattern.compile("00-([0-9a-f]{32})-([0-9a-f]{16})-([0-9a-f]{2})");
    private static final long NANOS_PER_MILLISECOND = 1_000_000L;
    private static final int FILTER_ORDER = -100;

    private final GatewayRequestMetrics metrics;
    private final Clock clock;

    public GatewayMetadataFilter(GatewayRequestMetrics metrics) {
        this(metrics, Clock.systemUTC());
    }

    GatewayMetadataFilter(GatewayRequestMetrics metrics, Clock clock) {
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public int getOrder() {
        return FILTER_ORDER;
    }

    @Override
    public Mono<Void> filter(
            ServerWebExchange exchange,
            org.springframework.cloud.gateway.filter.GatewayFilterChain chain) {
        Objects.requireNonNull(exchange, "exchange");
        Objects.requireNonNull(chain, "chain");

        long startedAtNanos = System.nanoTime();
        Instant requestTimestamp = clock.instant();
        String routeId = resolveRouteId(exchange);
        RequestMetadata metadata = createMetadata(
                exchange.getRequest(), requestTimestamp);

        ServerHttpRequest forwardedRequest = exchange.getRequest()
                .mutate()
                .headers(headers -> applyRequestMetadata(headers, routeId, metadata))
                .build();
        ServerWebExchange forwardedExchange = exchange.mutate()
                .request(forwardedRequest)
                .build();

        applyImmediateResponseHeaders(exchange.getResponse().getHeaders());
        exchange.getResponse().beforeCommit(() -> {
            applyResponseMetadata(
                    exchange.getResponse().getHeaders(),
                    routeId,
                    metadata,
                    startedAtNanos);
            return Mono.empty();
        });

        return chain.filter(forwardedExchange)
                .doFinally(signalType -> metrics.record(
                        routeId,
                        statusCode(exchange),
                        elapsedNanos(startedAtNanos),
                        signalType));
    }

    private void applyRequestMetadata(
            HttpHeaders headers,
            String routeId,
            RequestMetadata metadata) {
        headers.set(REQUEST_ID, metadata.requestId());
        headers.set(GATEWAY_TIMESTAMP, metadata.timestamp().toString());
        headers.set(GATEWAY_ROUTE, routeId);
        headers.set(TRACEPARENT, metadata.traceContext().asHeader());
        headers.set(TRACE_ID, metadata.traceContext().traceId());
        headers.set(SPAN_ID, metadata.traceContext().spanId());
    }

    private void applyImmediateResponseHeaders(HttpHeaders headers) {
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("X-Frame-Options", "DENY");
        headers.set("Referrer-Policy", "no-referrer");
        headers.set("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
    }

    private void applyResponseMetadata(
            HttpHeaders headers,
            String routeId,
            RequestMetadata metadata,
            long startedAtNanos) {
        headers.set(REQUEST_ID, metadata.requestId());
        headers.set(GATEWAY_TIMESTAMP, metadata.timestamp().toString());
        headers.set(GATEWAY_ROUTE, routeId);
        headers.set(TRACEPARENT, metadata.traceContext().asHeader());
        headers.set(TRACE_ID, metadata.traceContext().traceId());
        headers.set(SPAN_ID, metadata.traceContext().spanId());
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(
                elapsedNanos(startedAtNanos));
        headers.set(GATEWAY_DURATION, Long.toString(elapsedMillis));
        if (isFinancialRoute(routeId)) {
            headers.set(HttpHeaders.CACHE_CONTROL, "no-store");
            headers.set(HttpHeaders.PRAGMA, "no-cache");
        }
    }

    private String resolveRouteId(ServerWebExchange exchange) {
        Route route = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
        if (route == null || route.getId() == null || route.getId().isBlank()) {
            return UNMATCHED_ROUTE;
        }
        return route.getId().trim();
    }

    private RequestMetadata createMetadata(
            ServerHttpRequest request,
            Instant timestamp) {
        String requestId = UUID.randomUUID().toString();
        TraceContext traceContext = TraceContext.create(
                request.getHeaders().getFirst(TRACEPARENT));
        return new RequestMetadata(requestId, timestamp, traceContext);
    }

    private boolean isFinancialRoute(String routeId) {
        return "ledger-service".equals(routeId)
                || "pix-service".equals(routeId)
                || "credit-service".equals(routeId)
                || "mobile-bff".equals(routeId);
    }

    private int statusCode(ServerWebExchange exchange) {
        HttpStatusCode status = exchange.getResponse().getStatusCode();
        return status == null ? 0 : status.value();
    }

    private long elapsedNanos(long startedAtNanos) {
        return Math.max(0L, System.nanoTime() - startedAtNanos);
    }

    private record RequestMetadata(
            String requestId,
            Instant timestamp,
            TraceContext traceContext) {
    }

    private record TraceContext(
            String traceId,
            String spanId,
            String flags) {

        private static TraceContext create(String incoming) {
            TraceContext parsed = parse(incoming);
            String traceId = parsed == null ? randomTraceId() : parsed.traceId();
            String flags = parsed == null ? "01" : parsed.flags();
            return new TraceContext(traceId, randomSpanId(), flags);
        }

        private static TraceContext parse(String value) {
            if (value == null) {
                return null;
            }
            Matcher matcher = TRACE_PARENT_PATTERN.matcher(value);
            if (!matcher.matches()) {
                return null;
            }
            String traceId = matcher.group(1);
            String parentSpanId = matcher.group(2);
            if (allZero(traceId) || allZero(parentSpanId)) {
                return null;
            }
            return new TraceContext(traceId, parentSpanId, matcher.group(3));
        }

        private String asHeader() {
            return "00-" + traceId + "-" + spanId + "-" + flags;
        }

        private static String randomTraceId() {
            return UUID.randomUUID().toString().replace("-", "");
        }

        private static String randomSpanId() {
            String candidate = UUID.randomUUID()
                    .toString()
                    .replace("-", "")
                    .substring(0, 16);
            return allZero(candidate) ? "0000000000000001" : candidate;
        }

        private static boolean allZero(String value) {
            for (int index = 0; index < value.length(); index++) {
                if (value.charAt(index) != '0') {
                    return false;
                }
            }
            return true;
        }
    }

    public static final class GatewayRequestMetrics {

        private final int maximumRouteEntries;
        private final Map<String, RouteCounters> routes = new ConcurrentHashMap<>();
        private final Object routeLock = new Object();
        private final RouteCounters overflow = new RouteCounters();
        private final RouteCounters total = new RouteCounters();

        public GatewayRequestMetrics(int maximumRouteEntries) {
            if (maximumRouteEntries < 1) {
                throw new IllegalArgumentException(
                        "maximumRouteEntries must be positive");
            }
            this.maximumRouteEntries = maximumRouteEntries;
        }

        public void record(
                String routeId,
                int statusCode,
                long elapsedNanos,
                SignalType signalType) {
            String normalizedRoute = normalizeRoute(routeId);
            long duration = Math.max(0L, elapsedNanos);
            SignalType normalizedSignal = Objects.requireNonNull(
                    signalType, "signalType");
            RouteCounters routeCounters = countersFor(normalizedRoute);
            routeCounters.record(statusCode, duration, normalizedSignal);
            total.record(statusCode, duration, normalizedSignal);
        }

        public MetricsSnapshot snapshot() {
            Map<String, RouteMetricsSnapshot> snapshot = new TreeMap<>();
            routes.forEach((routeId, counters) -> snapshot.put(
                    routeId, counters.snapshot()));
            if (overflow.requests.sum() > 0) {
                snapshot.put(UNMATCHED_ROUTE, overflow.snapshot());
            }
            return new MetricsSnapshot(total.snapshot(), snapshot);
        }

        public RouteMetricsSnapshot snapshotFor(String routeId) {
            String normalizedRoute = normalizeRoute(routeId);
            RouteCounters counters = routes.get(normalizedRoute);
            if (counters == null) {
                return normalizedRoute.equals(UNMATCHED_ROUTE)
                        ? overflow.snapshot()
                        : RouteMetricsSnapshot.empty();
            }
            return counters.snapshot();
        }

        public int maximumRouteEntries() {
            return maximumRouteEntries;
        }

        private RouteCounters countersFor(String routeId) {
            RouteCounters existing = routes.get(routeId);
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
                RouteCounters created = new RouteCounters();
                routes.put(routeId, created);
                return created;
            }
        }

        private String normalizeRoute(String routeId) {
            return routeId == null || routeId.isBlank()
                    ? UNMATCHED_ROUTE
                    : routeId.trim();
        }
    }

    public static final class MetricsSnapshot {

        private final RouteMetricsSnapshot total;
        private final Map<String, RouteMetricsSnapshot> routes;

        private MetricsSnapshot(
                RouteMetricsSnapshot total,
                Map<String, RouteMetricsSnapshot> routes) {
            this.total = Objects.requireNonNull(total, "total");
            this.routes = Collections.unmodifiableMap(new LinkedHashMap<>(routes));
        }

        public RouteMetricsSnapshot total() {
            return total;
        }

        public Map<String, RouteMetricsSnapshot> routes() {
            return routes;
        }

        public long requestCount() {
            return total.requestCount();
        }

        public long successCount() {
            return total.successCount();
        }

        public long failureCount() {
            return total.failureCount();
        }

        public long cancellationCount() {
            return total.cancellationCount();
        }

        public long errorCount() {
            return total.errorCount();
        }

        public long totalDurationNanos() {
            return total.totalDurationNanos();
        }

        public double averageDurationMillis() {
            return total.averageDurationMillis();
        }

        public RouteMetricsSnapshot route(String routeId) {
            return routes.getOrDefault(
                    routeId,
                    RouteMetricsSnapshot.empty());
        }

        public Map<String, Object> asMap() {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("requestCount", requestCount());
            result.put("successCount", successCount());
            result.put("failureCount", failureCount());
            result.put("cancellationCount", cancellationCount());
            result.put("errorCount", errorCount());
            result.put("totalDurationNanos", totalDurationNanos());
            result.put("averageDurationMillis", averageDurationMillis());
            Map<String, Object> routeValues = new LinkedHashMap<>();
            routes.forEach((routeId, snapshot) ->
                    routeValues.put(routeId, snapshot.asMap()));
            result.put("routes", Collections.unmodifiableMap(routeValues));
            return Collections.unmodifiableMap(result);
        }
    }

    public static final class RouteMetricsSnapshot {

        private final long requestCount;
        private final long successCount;
        private final long failureCount;
        private final long cancellationCount;
        private final long errorCount;
        private final long totalDurationNanos;

        private RouteMetricsSnapshot(
                long requestCount,
                long successCount,
                long failureCount,
                long cancellationCount,
                long errorCount,
                long totalDurationNanos) {
            this.requestCount = requestCount;
            this.successCount = successCount;
            this.failureCount = failureCount;
            this.cancellationCount = cancellationCount;
            this.errorCount = errorCount;
            this.totalDurationNanos = totalDurationNanos;
        }

        public static RouteMetricsSnapshot empty() {
            return new RouteMetricsSnapshot(0, 0, 0, 0, 0, 0);
        }

        public long requestCount() {
            return requestCount;
        }

        public long successCount() {
            return successCount;
        }

        public long failureCount() {
            return failureCount;
        }

        public long cancellationCount() {
            return cancellationCount;
        }

        public long errorCount() {
            return errorCount;
        }

        public long totalDurationNanos() {
            return totalDurationNanos;
        }

        public double averageDurationMillis() {
            if (requestCount == 0) {
                return 0.0;
            }
            return totalDurationNanos / (double) requestCount
                    / NANOS_PER_MILLISECOND;
        }

        public boolean hasFailures() {
            return failureCount > 0 || errorCount > 0;
        }

        public Map<String, Long> asMap() {
            Map<String, Long> result = new LinkedHashMap<>();
            result.put("requestCount", requestCount);
            result.put("successCount", successCount);
            result.put("failureCount", failureCount);
            result.put("cancellationCount", cancellationCount);
            result.put("errorCount", errorCount);
            result.put("totalDurationNanos", totalDurationNanos);
            return Collections.unmodifiableMap(result);
        }
    }

    private static final class RouteCounters {

        private final LongAdder requests = new LongAdder();
        private final LongAdder successes = new LongAdder();
        private final LongAdder failures = new LongAdder();
        private final LongAdder cancellations = new LongAdder();
        private final LongAdder errors = new LongAdder();
        private final LongAdder durationNanos = new LongAdder();

        private void record(
                int statusCode,
                long elapsedNanos,
                SignalType signalType) {
            requests.increment();
            durationNanos.add(elapsedNanos);
            if (signalType == SignalType.CANCEL) {
                cancellations.increment();
                return;
            }
            if (signalType == SignalType.ON_ERROR) {
                errors.increment();
                failures.increment();
                return;
            }
            if (statusCode >= 200 && statusCode < 400) {
                successes.increment();
            } else {
                failures.increment();
            }
        }

        private RouteMetricsSnapshot snapshot() {
            return new RouteMetricsSnapshot(
                    requests.sum(),
                    successes.sum(),
                    failures.sum(),
                    cancellations.sum(),
                    errors.sum(),
                    durationNanos.sum());
        }
    }
}

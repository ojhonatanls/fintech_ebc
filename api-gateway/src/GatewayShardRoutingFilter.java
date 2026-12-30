// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.gateway;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeoutException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.codec.DecodingException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Component
@ConditionalOnProperty(
        name = "ebc.shards.routing-enabled",
        havingValue = "true")
public final class GatewayShardRoutingFilter implements GlobalFilter, Ordered {

    public static final String TENANT_ID = "X-Tenant-ID";
    public static final String SHARD_ID = "X-Storage-Shard";
    public static final String SHARD_GENERATION = "X-Shard-Generation";
    private static final int FILTER_ORDER = -90;
    private static final String ROUTE_ENDPOINT = "/v1/tenant-routes";

    private final WebClient routingClient;
    private final String routeId;
    private final Duration timeout;

    public GatewayShardRoutingFilter(
            WebClient.Builder webClientBuilder,
            @Value("${ebc.shards.router-uri}") String routerUri,
            @Value("${ebc.shards.route-id:ledger-service}") String routeId,
            @Value("${ebc.shards.request-timeout:PT0.5S}") Duration timeout) {
        this(
                Objects.requireNonNull(webClientBuilder, "webClientBuilder")
                        .baseUrl(routerUri)
                        .build(),
                routeId,
                timeout);
    }

    GatewayShardRoutingFilter(
            WebClient routingClient,
            String routeId,
            Duration timeout) {
        this.routingClient = Objects.requireNonNull(
                routingClient,
                "routingClient");
        this.routeId = requiredText(routeId, "routeId");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException(
                    "timeout must be positive");
        }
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
        ServerHttpRequest sanitizedRequest = exchange.getRequest()
                .mutate()
                .headers(headers -> {
                    headers.remove(SHARD_ID);
                    headers.remove(SHARD_GENERATION);
                })
                .build();
        Route route = exchange.getAttribute(
                ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
        if (route == null || !routeId.equals(route.getId())) {
            return chain.filter(exchange.mutate()
                    .request(sanitizedRequest)
                    .build());
        }
        String tenantId = exchange.getRequest().getHeaders()
                .getFirst(TENANT_ID);
        if (tenantId == null
                || tenantId.isBlank()
                || !tenantId.equals(tenantId.trim())
                || tenantId.length() > 128) {
            exchange.getResponse().setStatusCode(HttpStatus.BAD_REQUEST);
            return exchange.getResponse().setComplete();
        }
        return resolve(tenantId)
                .flatMap(decision -> {
                    ServerHttpRequest routedRequest = sanitizedRequest.mutate()
                            .headers(headers -> {
                                headers.set(TENANT_ID, decision.tenantId());
                                headers.set(SHARD_ID, decision.shardId());
                                headers.set(
                                        SHARD_GENERATION,
                                        Long.toString(
                                                decision.topologyGeneration()));
                            })
                            .build();
                    return chain.filter(exchange.mutate()
                            .request(routedRequest)
                            .build());
                })
                .onErrorResume(error -> respondToRoutingFailure(exchange, error));
    }

    private Mono<ShardRoutingDecisionContract> resolve(String tenantId) {
        return routingClient.post()
                .uri(ROUTE_ENDPOINT)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of(TENANT_ID_FIELD, tenantId))
                .retrieve()
                .bodyToMono(new ParameterizedTypeReference<Map<String, Object>>() { })
                .map(payload -> ShardRoutingDecisionContract.fromMap(
                        payload,
                        tenantId))
                .timeout(timeout);
    }

    private Mono<Void> respondToRoutingFailure(
            ServerWebExchange exchange,
            Throwable error) {
        HttpStatus status;
        if (error instanceof TimeoutException) {
            status = HttpStatus.GATEWAY_TIMEOUT;
        } else if (error instanceof WebClientRequestException) {
            status = HttpStatus.SERVICE_UNAVAILABLE;
        } else if (error instanceof WebClientResponseException response) {
            status = response.getStatusCode().value() == HttpStatus.NOT_FOUND.value()
                    ? HttpStatus.NOT_FOUND
                    : response.getStatusCode().is5xxServerError()
                            ? HttpStatus.SERVICE_UNAVAILABLE
                            : HttpStatus.BAD_GATEWAY;
        } else if (error instanceof IllegalArgumentException
                || error instanceof DecodingException) {
            status = HttpStatus.BAD_GATEWAY;
        } else {
            return Mono.error(error);
        }
        exchange.getResponse().setStatusCode(status);
        return exchange.getResponse().setComplete();
    }

    private static final String TENANT_ID_FIELD = "tenantId";

    private String requiredText(String value, String field) {
        if (value == null
                || value.isBlank()
                || !value.equals(value.trim())) {
            throw new IllegalArgumentException(
                    field + " must be canonical non-empty text");
        }
        return value;
    }
}

package br.com.ebc.gateway;

import java.time.Instant;
import java.util.UUID;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.http.server.reactive.ServerHttpRequest;

/**
 * API Gateway Central do Ecossistema EBC.
 * Centraliza roteamento e metadados para rastrear chamadas entre servicos.
 */
@SpringBootApplication
public class GatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }

    @Bean
    public RouteLocator customRouteLocator(
            RouteLocatorBuilder builder,
            @Value("${ebc.services.ledger}") String ledgerService,
            @Value("${ebc.services.pix}") String pixService,
            @Value("${ebc.services.credit}") String creditService,
            @Value("${ebc.services.bff}") String bffService) {
        return builder.routes()
                .route("ledger-service", r -> r.path("/api/ledger/**")
                        .filters(f -> f.stripPrefix(2))
                        .uri(ledgerService))
                .route("pix-service", r -> r.path("/api/pix/**")
                        .filters(f -> f.stripPrefix(1))
                        .uri(pixService))
                .route("credit-service", r -> r.path("/api/credit/**")
                        .filters(f -> f.stripPrefix(2))
                        .uri(creditService))
                .route("mobile-bff", r -> r.path("/api/bff/**")
                        .filters(f -> f.stripPrefix(1))
                        .uri(bffService))
                .build();
    }

    @Bean
    public GlobalFilter requestMetadataFilter() {
        return (exchange, chain) -> {
            String requestId = UUID.randomUUID().toString();
            ServerHttpRequest request = exchange.getRequest().mutate()
                    .headers(headers -> {
                        headers.set("X-Request-ID", requestId);
                        headers.set("X-Gateway-Timestamp", Instant.now().toString());
                    })
                    .build();
            exchange.getResponse().getHeaders().set("X-Content-Type-Options", "nosniff");
            exchange.getResponse().getHeaders().set("X-Frame-Options", "DENY");
            return chain.filter(exchange.mutate().request(request).build());
        };
    }
}

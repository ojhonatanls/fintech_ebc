package br.com.ebc.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import reactor.core.publisher.Mono;

/**
 * API Gateway Central do Ecossistema EBC.
 * Responsável por roteamento, rate-limiting, CORS e injeção de headers de segurança.
 */
@SpringBootApplication
public class GatewayApplication {
    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }

    @Bean
    public RouteLocator customRouteLocator(RouteLocatorBuilder builder) {
        return builder.routes()
                .route("ledger-service", r -> r.path("/api/ledger/**")
                        .filters(f -> f.stripPrefix(1))
                        .uri("http://localhost:8080"))
                .route("pix-service", r -> r.path("/api/pix/**")
                        .uri("http://localhost:8081"))
                .route("credit-service", r -> r.path("/api/credit/**")
                        .uri("http://localhost:8082"))
                .build();
    }

    @Bean
    public GlobalFilter customGlobalFilter() {
        return (exchange, chain) -> {
            exchange.getRequest().mutate()
                    .header("X-Gateway-Timestamp", String.valueOf(System.currentTimeMillis()))
                    .header("X-Request-ID", java.util.UUID.randomUUID().toString())
                    .build();
            return chain.filter(exchange);
        };
    }
}

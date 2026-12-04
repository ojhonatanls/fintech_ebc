package br.com.ebc.gateway;

import java.time.Instant;
import java.util.UUID;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.gateway.filter.GlobalFilter;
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

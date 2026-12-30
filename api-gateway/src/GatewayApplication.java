// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.context.annotation.Bean;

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
    public GatewayMetadataFilter.GatewayRequestMetrics gatewayRequestMetrics() {
        return new GatewayMetadataFilter.GatewayRequestMetrics(128);
    }

    @Bean
    public GlobalFilter requestMetadataFilter(
            GatewayMetadataFilter.GatewayRequestMetrics metrics) {
        return new GatewayMetadataFilter(metrics);
    }

    @Bean
    public GatewayIdempotencyFilter.GatewayIdempotencyMetrics
            gatewayIdempotencyMetrics() {
        return new GatewayIdempotencyFilter.GatewayIdempotencyMetrics(128);
    }

    @Bean
    public GlobalFilter gatewayIdempotencyFilter(
            GatewayIdempotencyFilter.GatewayIdempotencyMetrics metrics) {
        return new GatewayIdempotencyFilter(metrics);
    }
}

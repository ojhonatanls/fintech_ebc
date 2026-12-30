// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.config.swagger;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Configuração da Documentação API (OpenAPI/Swagger).
 * Essencial para integração com times de Frontend e Mobile.
 */
@Configuration
public class SwaggerConfig {

    @Bean
    public OpenAPI customOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("Evolution Bank Corp. API")
                        .version("1.0.0")
                        .description("Documentação oficial dos endpoints do Core Banking EBC. " +
                                "Ambiente de Homologação v4.2.1")
                        .contact(new Contact()
                                .name("Equipe de Arquitetura EBC")
                                .email("arquitetura@evolutionbank.com.br"))
                        .license(new License()
                                .name("Proprietary")
                                .url("https://evolutionbank.com.br/license")));
    }
}

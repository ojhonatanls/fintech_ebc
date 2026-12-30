// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.config.security;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtServiceTest {

    private static final String CHAVE_PRINCIPAL = codificar("0123456789abcdef0123456789abcdef");
    private static final String CHAVE_ALTERNATIVA = codificar("fedcba9876543210fedcba9876543210");

    @AfterEach
    void limparContextoDeSeguranca() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void tokenAssinadoPodeSerValidadoPeloMesmoServico() {
        JwtService jwtService = new JwtService(CHAVE_PRINCIPAL, 60_000);
        String token = jwtService.generateToken(Map.of("perfil", "CLIENTE"), "cliente@ebc.com");

        assertEquals("cliente@ebc.com", jwtService.extractUsername(token));
        assertTrue(jwtService.isTokenValid(token, "cliente@ebc.com"));
        assertFalse(jwtService.isTokenValid(token, "outro@ebc.com"));
    }

    @Test
    void rejeitaTokenAssinadoComOutraChave() {
        JwtService emissor = new JwtService(CHAVE_ALTERNATIVA, 60_000);
        JwtService validador = new JwtService(CHAVE_PRINCIPAL, 60_000);
        String token = emissor.generateToken(Map.of(), "cliente@ebc.com");

        assertFalse(validador.isTokenValid(token, "cliente@ebc.com"));
    }

    @Test
    void rejeitaTokenSemExpiracao() {
        JwtService jwtService = new JwtService(CHAVE_PRINCIPAL, 60_000);
        String token = Jwts.builder()
                .setSubject("cliente@ebc.com")
                .signWith(Keys.hmacShaKeyFor(Decoders.BASE64.decode(CHAVE_PRINCIPAL)),
                        SignatureAlgorithm.HS256)
                .compact();

        assertFalse(jwtService.isTokenValid(token, "cliente@ebc.com"));
        assertThrows(IllegalArgumentException.class, () -> jwtService.extractUsername(token));
    }

    @Test
    void rejeitaValidadeNaoPositiva() {
        assertThrows(IllegalArgumentException.class,
                () -> new JwtService(CHAVE_PRINCIPAL, 0));
    }

    @Test
    void filtroSegueComoAnonimoQuandoTokenBearerEstaInvalido() throws Exception {
        SecurityFilter filter = new SecurityFilter(new JwtService(CHAVE_PRINCIPAL, 60_000));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer token-malformado");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertNull(SecurityContextHolder.getContext().getAuthentication());
        assertNotNull(chain.getRequest());
    }

    @Test
    void filtroAutenticaTokenBearerValido() throws Exception {
        JwtService jwtService = new JwtService(CHAVE_PRINCIPAL, 60_000);
        SecurityFilter filter = new SecurityFilter(jwtService);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization",
                "Bearer " + jwtService.generateToken(Map.of(), "cliente@ebc.com"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        assertNotNull(authentication);
        assertEquals("cliente@ebc.com", authentication.getPrincipal());
        assertTrue(authentication.isAuthenticated());
    }

    private static String codificar(String valor) {
        return Base64.getEncoder().encodeToString(valor.getBytes(StandardCharsets.UTF_8));
    }
}

// Copyright (c) 2026 Jhonatan Lucas Santos (UTFPR)
// SPDX-License-Identifier: AGPL-3.0-only

package br.com.ebc.core.config.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.security.Key;
import java.util.Date;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

@Service
public class JwtService {

    private final Key signingKey;
    private final long tokenValidityMillis;

    public JwtService(
            @Value("${jwt.secret}") String secretKey,
            @Value("${jwt.expiration}") long tokenValidityMillis) {
        if (secretKey == null || secretKey.isBlank()) {
            throw new IllegalArgumentException("A chave de assinatura JWT deve ser configurada");
        }
        if (tokenValidityMillis <= 0) {
            throw new IllegalArgumentException("A validade do token JWT deve ser positiva");
        }

        this.signingKey = Keys.hmacShaKeyFor(Decoders.BASE64.decode(secretKey.trim()));
        this.tokenValidityMillis = tokenValidityMillis;
    }

    public String extractUsername(String token) {
        return extractClaim(token, Claims::getSubject);
    }

    public Date extractExpiration(String token) {
        return extractClaim(token, Claims::getExpiration);
    }

    public <T> T extractClaim(String token, Function<Claims, T> claimsResolver) {
        Claims claims = extractAllClaims(token);
        Objects.requireNonNull(claimsResolver, "claimsResolver");
        return claimsResolver.apply(claims);
    }

    private Claims extractAllClaims(String token) {
        Claims claims = Jwts.parserBuilder()
                .setSigningKey(signingKey)
                .build()
                .parseClaimsJws(token)
                .getBody();
        if (claims.getExpiration() == null) {
            throw new IllegalArgumentException("O token JWT precisa ter data de expiracao");
        }
        return claims;
    }

    public String generateToken(Map<String, Object> extraClaims, String username) {
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("O titular do token JWT deve ser informado");
        }
        return buildToken(extraClaims, username);
    }

    private String buildToken(Map<String, Object> extraClaims, String subject) {
        Date issuedAt = new Date();
        Date expiration = new Date(Math.addExact(issuedAt.getTime(), tokenValidityMillis));
        return Jwts.builder()
                .setClaims(extraClaims == null ? Map.of() : extraClaims)
                .setSubject(subject)
                .setIssuedAt(issuedAt)
                .setExpiration(expiration)
                .signWith(signingKey, SignatureAlgorithm.HS256)
                .compact();
    }

    public boolean isTokenValid(String token, String username) {
        try {
            String extractedUsername = extractUsername(token);
            return username != null && !username.isBlank() && username.equals(extractedUsername);
        } catch (JwtException | IllegalArgumentException e) {
            return false;
        }
    }
}

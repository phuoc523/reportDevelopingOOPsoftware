package com.scentstation.identity.security.jwt;

import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import io.jsonwebtoken.security.SignatureException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class JwtServiceSecurityTest {
    private static final String SECRET = Base64.getEncoder().encodeToString(
        "identity-security-test-signing-key-2026".getBytes(StandardCharsets.UTF_8));

    @Test
    void missingTokenVersionFailsClosed() {
        String token = Jwts.builder().subject("legacy")
            .expiration(new Date(System.currentTimeMillis() + 60_000))
            .signWith(Keys.hmacShaKeyFor(Base64.getDecoder().decode(SECRET)))
            .compact();

        assertEquals(-1L, new JwtService(SECRET, 60_000).readSession(token).tokenVersion());
    }

    @Test
    void rejectsExpiredJwt() {
        String token = Jwts.builder().subject("expired")
            .expiration(new Date(0))
            .signWith(Keys.hmacShaKeyFor(Base64.getDecoder().decode(SECRET)))
            .compact();

        assertThrows(ExpiredJwtException.class, () -> new JwtService(SECRET, 60_000).readSession(token));
    }

    @Test
    void rejectsJwtSignedByAnotherKey() {
        String token = Jwts.builder().subject("untrusted")
            .expiration(new Date(System.currentTimeMillis() + 60_000))
            .signWith(Jwts.SIG.HS256.key().build())
            .compact();

        assertThrows(SignatureException.class, () -> new JwtService(SECRET, 60_000).readSession(token));
    }
}

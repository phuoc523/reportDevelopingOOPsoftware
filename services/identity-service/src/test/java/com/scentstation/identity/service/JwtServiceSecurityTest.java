package com.scentstation.identity.service;

import com.scentstation.identity.entity.Role;
import com.scentstation.identity.entity.User;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class JwtServiceSecurityTest {
    private static final String SECRET = Base64.getEncoder().encodeToString(
        "identity-security-test-signing-key-2026".getBytes(StandardCharsets.UTF_8));

    @Test
    void missingTokenVersionFailsClosed() {
        String token = Jwts.builder().subject("legacy")
            .expiration(new Date(System.currentTimeMillis() + 60_000))
            .signWith(Keys.hmacShaKeyFor(Base64.getDecoder().decode(SECRET)))
            .compact();

        assertEquals(-1L, new JwtService(SECRET, 60_000).extractTokenVersion(token));
    }

    @Test
    void generatedTokenCanBeValidatedWithItsUsernameAndTokenVersion() {
        JwtService jwtService = new JwtService(SECRET, 60_000);
        User user = new User("kiosk.customer", "customer@example.com", "hash", "Kiosk Customer", Role.CUSTOMER);
        user.revokeSessions();

        String token = jwtService.generateToken(user);

        assertEquals("kiosk.customer", jwtService.extractUsername(token));
        assertEquals(user.getTokenVersion(), jwtService.extractTokenVersion(token));
    }
}

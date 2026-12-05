package com.scentstation.identity.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
// TV1 [P1-03] Association với StringRedisTemplate để giới hạn lượt đăng nhập (8 lượt/300 giây); không phải Entity phiên đăng nhập.
public class LoginAttemptSecurity {
    private static final long LIMIT = 8;
    private static final String WINDOW_SECONDS = "300";
    private static final DefaultRedisScript<Long> RESERVE = new DefaultRedisScript<>("""
        local count = tonumber(redis.call('GET', KEYS[1]) or '0')
        if count >= tonumber(ARGV[1]) then return math.max(1, redis.call('TTL', KEYS[1])) end
        if redis.call('INCR', KEYS[1]) == 1 then redis.call('EXPIRE', KEYS[1], ARGV[2]) end
        return 0
        """, Long.class);

    private final StringRedisTemplate redis;

    public LoginAttemptSecurity(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public void reserve(Long userId, String username) {
        String identity = userId == null ? "unknown:" + username.strip().toLowerCase(Locale.ROOT)
            : "account:" + userId;
        Long retryAfter;
        try {
            retryAfter = redis.execute(RESERVE, List.of(key(identity)), Long.toString(LIMIT), WINDOW_SECONDS);
        } catch (DataAccessException ex) {
            throw unavailable(ex);
        }
        if (retryAfter == null) throw unavailable(null);
        if (retryAfter > 0) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many login attempts") {
                @Override
                public HttpHeaders getHeaders() {
                    var headers = new HttpHeaders();
                    headers.set(HttpHeaders.RETRY_AFTER, retryAfter.toString());
                    return headers;
                }
            };
        }
    }

    private static String key(String identity) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(identity.getBytes(StandardCharsets.UTF_8));
            return "scentstation:identity:v1:login-attempt:" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static ResponseStatusException unavailable(Throwable cause) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Login temporarily unavailable", cause);
    }
}

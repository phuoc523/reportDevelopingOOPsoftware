package com.scentstation.identity.security;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class LoginAttemptSecurityTest {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final LoginAttemptSecurity security = new LoginAttemptSecurity(redis);

    @Test
    void accountBucketIsSharedAcrossUsernameVariantsAndReturnsRemainingWindow() {
        when(redis.execute(any(RedisScript.class), anyList(), eq("8"), eq("300")))
            .thenReturn(0L, 42L);
        security.reserve(42L, "Alice");
        var ex = assertThrows(ResponseStatusException.class, () -> security.reserve(42L, "ALICE"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getStatusCode());
        assertEquals("42", ex.getHeaders().getFirst("Retry-After"));
        var keys = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(redis, times(2)).execute(any(RedisScript.class), keys.capture(), eq("8"), eq("300"));
        assertEquals(keys.getAllValues().get(0), keys.getAllValues().get(1));
        assertTrue(keys.getValue().getFirst().toString().matches("scentstation:identity:v1:login-attempt:[a-f0-9]{64}"));
    }

    @Test
    void redisOutageFailsClosed() {
        when(redis.execute(any(RedisScript.class), anyList(), eq("8"), eq("300")))
            .thenThrow(new RedisConnectionFailureException("offline"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE,
            assertThrows(ResponseStatusException.class, () -> security.reserve(null, "unknown")).getStatusCode());
    }
}

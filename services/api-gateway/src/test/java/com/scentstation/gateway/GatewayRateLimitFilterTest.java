package com.scentstation.gateway;

import com.scentstation.gateway.filter.GatewayRateLimitFilter;
import com.scentstation.gateway.security.RateLimitIdentityResolver;
import com.scentstation.gateway.store.GatewayRateLimitStore;
import com.scentstation.gateway.store.RedisGatewayRateLimitStore;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

class GatewayRateLimitFilterTest {
    @Test
    void returns429WhenTrustedIdentityExceedsTheWindowLimit() {
        GatewayRateLimitFilter filter = new GatewayRateLimitFilter(
                exchange -> Mono.just("identity:12:8"),
                (key, window) -> Mono.just(3L),
                true,
                2,
                Duration.ofMinutes(1)
        );
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/products").build());
        AtomicBoolean forwarded = new AtomicBoolean();

        filter.filter(exchange, ignored -> {
            forwarded.set(true);
            return Mono.empty();
        }).block();

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, exchange.getResponse().getStatusCode());
        assertEquals("60", exchange.getResponse().getHeaders().getFirst("Retry-After"));
        assertTrue(!forwarded.get());
    }

    @Test
    void redisFailureReturns503AndNeverForwardsTheRequest() {
        GatewayRateLimitFilter filter = new GatewayRateLimitFilter(
                exchange -> Mono.just("identity:12:8"),
                (key, window) -> Mono.error(new RedisConnectionFailureException("Redis unavailable")),
                true,
                2,
                Duration.ofMinutes(1)
        );
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/orders").build());
        AtomicBoolean forwarded = new AtomicBoolean();

        filter.filter(exchange, ignored -> {
            forwarded.set(true);
            return Mono.empty();
        }).block();

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, exchange.getResponse().getStatusCode());
        assertTrue(!forwarded.get());
    }

    @Test
    void errorsFromForwardedRequestsAreHandledByTheGatewayRatherThanTheLimiter() {
        var filter = new GatewayRateLimitFilter(
                exchange -> Mono.just("identity:12:8"),
                (key, window) -> Mono.just(1L),
                true, 2, Duration.ofMinutes(1));
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/orders").build());
        assertThrows(RedisConnectionFailureException.class, () -> filter.filter(exchange,
                ignored -> Mono.error(new RedisConnectionFailureException("Downstream failure"))).block());
    }

    @Test
    void healthChecksAndCorsPreflightBypassRateLimiting() {
        RateLimitIdentityResolver resolver = exchange -> Mono.error(
                new AssertionError("bypassed requests must not resolve an identity"));
        GatewayRateLimitStore store = (key, window) -> Mono.error(
                new AssertionError("bypassed requests must not access Redis"));
        GatewayRateLimitFilter filter = new GatewayRateLimitFilter(
                resolver, store, true, 2, Duration.ofMinutes(1));
        for (MockServerHttpRequest request : new MockServerHttpRequest[] {
                MockServerHttpRequest.options("/api/products").build(),
                MockServerHttpRequest.get("/actuator/health").build(),
                MockServerHttpRequest.get("/api/auth/health").build()
        }) {
            var exchange = MockServerWebExchange.from(request);
            AtomicBoolean forwarded = new AtomicBoolean();
            filter.filter(exchange, ignored -> {
                forwarded.set(true);
                return Mono.empty();
            }).block();
            assertTrue(forwarded.get());
        }
    }

    @Test
    void disabledRateLimitPassesThroughWithoutRedis() {
        GatewayRateLimitFilter filter = new GatewayRateLimitFilter(
                exchange -> Mono.error(new AssertionError("disabled rate limiter must not resolve identity")),
                (key, window) -> Mono.error(new AssertionError("disabled rate limiter must not use Redis")),
                false,
                2,
                Duration.ofMinutes(1)
        );
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/products").build());
        AtomicBoolean forwarded = new AtomicBoolean();

        filter.filter(exchange, ignored -> {
            forwarded.set(true);
            return Mono.empty();
        }).block();

        assertTrue(forwarded.get());
    }

    @Test
    void rejectsWindowsBelowRedisMillisecondPrecision() {
        assertThrows(IllegalArgumentException.class, () -> new GatewayRateLimitFilter(
                exchange -> Mono.just("identity:12:8"),
                (key, window) -> Mono.just(1L),
                true,
                2,
                Duration.ofNanos(999_999)
        ));
    }

    @Test
    void redisStoreRejectsSubMillisecondWindowBeforeAccessingRedis() {
        var redis = mock(ReactiveStringRedisTemplate.class);
        var store = new RedisGatewayRateLimitStore(redis);

        assertThrows(IllegalArgumentException.class,
                () -> store.increment("test-key", Duration.ofNanos(999_999)).block());
        verifyNoInteractions(redis);
    }

    @Test
    void authenticationAndAdministrationUseIndependentBudgets() {
        var keys = new java.util.ArrayList<String>();
        var filter = new GatewayRateLimitFilter(exchange -> Mono.just("identity:12:8"),
            (key, window) -> { keys.add(key); return Mono.just(31L); }, true, 120, Duration.ofMinutes(1));
        var auth = MockServerWebExchange.from(MockServerHttpRequest.post("/api/auth/login").build());
        var admin = MockServerWebExchange.from(MockServerHttpRequest.get("/api/brand/users/search").build());
        filter.filter(auth, ignored -> Mono.error(new AssertionError("authentication ceiling"))).block();
        filter.filter(admin, ignored -> Mono.empty()).block();
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, auth.getResponse().getStatusCode());
        assertTrue(auth.getResponse().getBodyAsString().block().contains("RATE_LIMIT_EXCEEDED"));
        assertTrue(admin.getResponse().getStatusCode() == null);
        assertTrue(!keys.get(0).equals(keys.get(1)));
    }

    @Test
    void matchesTheDecodedNamespaceWithoutMatchingLookalikePrefixes() {
        var keys = new java.util.ArrayList<String>();
        var filter = new GatewayRateLimitFilter(exchange -> Mono.just("identity:12:8"),
            (key, window) -> { keys.add(key); return Mono.just(1L); }, true, 120, Duration.ofMinutes(1));
        for (String path : java.util.List.of("/api/auth/login", "/api/%61uth/login", "/api/authentication")) {
            var request = MockServerHttpRequest.method(org.springframework.http.HttpMethod.GET,
                java.net.URI.create(path)).build();
            filter.filter(MockServerWebExchange.from(request), ignored -> Mono.empty()).block();
        }
        assertEquals(keys.get(0), keys.get(1));
        assertTrue(!keys.get(0).equals(keys.get(2)));
    }
}

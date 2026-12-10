package com.scentstation.identity.cache;

import com.scentstation.identity.entity.Tenant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scentstation.identity.security.LoginAttemptSecurity;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.utility.DockerImageName;

class RedisTenantProfileCacheIntegrationTest {
    private static GenericContainer<?> container;

    private static LettuceConnectionFactory connectionFactory;
    private static StringRedisTemplate redis;

    @BeforeAll
    static void connectToRedis() {
        connectionFactory = connect();
        redis = new StringRedisTemplate(connectionFactory);
        redis.afterPropertiesSet();
    }

    private static LettuceConnectionFactory connect() {
        String host = System.getenv("TV1_TEST_REDIS_HOST");
        int port = 6379;
        if (host == null || host.isBlank()) {
            assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Redis integration requires Docker or TV1_TEST_REDIS_HOST");
            container = new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine"))
                    .withExposedPorts(6379);
            container.start();
            host = container.getHost();
            port = container.getMappedPort(6379);
        } else {
            String configuredPort = System.getenv("TV1_TEST_REDIS_PORT");
            if (configuredPort != null) port = Integer.parseInt(configuredPort);
        }
        var factory = new LettuceConnectionFactory(host, port);
        factory.afterPropertiesSet();
        return factory;
    }

    @AfterAll
    static void closeRedis() {
        try {
            if (connectionFactory != null) connectionFactory.destroy();
        } finally {
            if (container != null) container.stop();
        }
    }

    @Test
    void cachesProfilesByTenantWithTtlAndEvicts() {
        RedisTenantProfileCache cache = new RedisTenantProfileCache(redis, new ObjectMapper(), Duration.ofSeconds(60));
        TenantProfileSnapshot tenantOne = new TenantProfileSnapshot(
                71001L, "one", "Tenant One", null, "one", null, null, null);
        TenantProfileSnapshot tenantTwo = new TenantProfileSnapshot(
                71002L, "two", "Tenant Two", null, "two", null, null, null);

        assertEquals("PONG", redis.getConnectionFactory().getConnection().ping());
        assertNull(cache.get(tenantOne.id()));
        cache.put(tenantOne.id(), tenantOne);
        cache.put(tenantTwo.id(), tenantTwo);

        assertEquals(tenantOne, cache.get(tenantOne.id()));
        assertEquals(tenantTwo, cache.get(tenantTwo.id()));
        assertEquals(60, redis.getExpire(RedisTenantProfileCache.key(tenantOne.id())));

        cache.evict(tenantOne.id());
        assertNull(cache.get(tenantOne.id()));
        assertEquals(tenantTwo, cache.get(tenantTwo.id()));
    }

    @Test
    void profileTtlExpires() throws InterruptedException {
        RedisTenantProfileCache cache = new RedisTenantProfileCache(redis, new ObjectMapper(), Duration.ofMillis(100));
        TenantProfileSnapshot profile = new TenantProfileSnapshot(
                71003L, "three", "Tenant Three", null, null, null, null, null);

        cache.put(profile.id(), profile);
        Thread.sleep(250);

        assertNull(cache.get(profile.id()));
    }

    @Test
    void loginBudgetStopsAtEightReservationsAndReportsExpiry() {
        var limiter = new LoginAttemptSecurity(redis);
        String username = UUID.randomUUID().toString();
        for (int i = 0; i < 8; i++) {
            limiter.reserve(null, username);
        }
        var failure = assertThrows(ResponseStatusException.class, () -> limiter.reserve(null, username));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, failure.getStatusCode());
        long seconds = Long.parseLong(failure.getHeaders().getFirst("Retry-After"));
        assertTrue(seconds > 0 && seconds <= 300);
    }
}

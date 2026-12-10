package com.scentstation.gateway;

import com.scentstation.gateway.store.RedisGatewayRateLimitStore;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.utility.DockerImageName;

class RedisGatewayRateLimitIntegrationTest {
    private static GenericContainer<?> container;

    private static LettuceConnectionFactory connectionFactory;
    private static ReactiveStringRedisTemplate redis;

    @BeforeAll
    static void connectToRedis() {
        connectionFactory = connect();
        redis = new ReactiveStringRedisTemplate(connectionFactory);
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
    void incrementsAtomicallyAndExpiresTheRateWindow() throws InterruptedException {
        RedisGatewayRateLimitStore store = new RedisGatewayRateLimitStore(redis);
        String key = "scentstation:gateway:v1:rate-limit:integration-test";

        assertEquals("PONG", connectionFactory.getConnection().ping());
        assertEquals(1L, store.increment(key, Duration.ofMillis(150)).block());
        assertEquals(2L, store.increment(key, Duration.ofMillis(150)).block());
        Thread.sleep(300);
        assertEquals(1L, store.increment(key, Duration.ofMillis(150)).block());
    }
}

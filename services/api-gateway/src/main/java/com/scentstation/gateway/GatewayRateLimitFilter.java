package com.scentstation.gateway;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.PathContainer.PathSegment;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import reactor.core.publisher.Mono;

@Component
// TV1 [P1-07/P1-08] Realization của GlobalFilter, Ordered; phụ thuộc RateLimitIdentityResolver và GatewayRateLimitStore qua interface (đa hình).
public class GatewayRateLimitFilter implements GlobalFilter, Ordered {
    private static final String KEY_PREFIX = "scentstation:gateway:v1:rate-limit:";

    private final RateLimitIdentityResolver identityResolver;
    private final GatewayRateLimitStore store;
    private final boolean enabled;
    private final long requestLimit;
    private final Duration window;

    public GatewayRateLimitFilter(
            RateLimitIdentityResolver identityResolver,
            GatewayRateLimitStore store,
            @Value("${gateway.rate-limit.enabled:true}") boolean enabled,
            @Value("${gateway.rate-limit.requests-per-minute:120}") long requestLimit,
            @Value("${gateway.rate-limit.window:1m}") Duration window
    ) {
        if (requestLimit <= 0 || window.isZero() || window.isNegative()) {
            throw new IllegalArgumentException("Gateway rate-limit settings must be positive");
        }
        this.identityResolver = identityResolver;
        this.store = store;
        this.enabled = enabled;
        this.requestLimit = requestLimit;
        this.window = window;
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 1;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        if (!enabled || shouldBypass(exchange)) {
            return chain.filter(exchange);
        }
        Group group = Group.forPath(exchange.getRequest().getPath().pathWithinApplication().elements());
        long limit = Math.min(requestLimit, group.ceiling);
        return identityResolver.resolve(exchange)
                .flatMap(identity -> store.increment(redisKey(group, identity), window))
                .onErrorResume(DataAccessException.class, ignored -> unavailable(exchange))
                .onErrorResume(RateLimitIdentityUnavailableException.class, ignored -> unavailable(exchange))
                .flatMap(count -> {
                    if (count <= limit) {
                        return chain.filter(exchange);
                    }
                    exchange.getResponse().getHeaders().set("Retry-After",
                            Long.toString(Math.max(1, window.toSeconds())));
                    return error(exchange, HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMIT_EXCEEDED");
                });
    }

    private boolean shouldBypass(ServerWebExchange exchange) {
        String path = exchange.getRequest().getPath().value();
        return HttpMethod.OPTIONS.equals(exchange.getRequest().getMethod())
                || "/actuator/health".equals(path)
                || "/api/auth/health".equals(path);
    }

    private String redisKey(Group group, String identity) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(identity.getBytes(StandardCharsets.UTF_8));
            return group.keyPrefix + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required for rate-limit key hashing", exception);
        }
    }

    private Mono<Long> unavailable(ServerWebExchange exchange) {
        return error(exchange, HttpStatus.SERVICE_UNAVAILABLE, "RATE_LIMIT_UNAVAILABLE").then(Mono.empty());
    }

    private Mono<Void> error(ServerWebExchange exchange, HttpStatus status, String code) {
        var response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        String json = "{\"timestamp\":\"" + Instant.now() + "\",\"status\":" + status.value() + ",\"code\":\"" + code
            + "\",\"error\":\"" + status.getReasonPhrase() + "\"}";
        return response.writeWith(Mono.just(response.bufferFactory().wrap(json.getBytes(StandardCharsets.UTF_8))));
    }

    private enum Group {
        AUTHENTICATION(30), ADMINISTRATION(60), DEFAULT(Long.MAX_VALUE);

        private final long ceiling;
        private final String keyPrefix;

        Group(long ceiling) {
            this.ceiling = ceiling;
            this.keyPrefix = KEY_PREFIX + name().toLowerCase(Locale.ROOT) + ":";
        }

        static Group forPath(List<PathContainer.Element> elements) {
            if (elements.size() < 2 || !(elements.get(1) instanceof PathSegment root)) return DEFAULT;
            String prefix = root.valueToMatch();
            if ("api".equals(prefix)) {
                if (elements.size() < 4 || !(elements.get(3) instanceof PathSegment namespace)) return DEFAULT;
                return classify(namespace.valueToMatch());
            }
            if (!prefix.startsWith("api/")) return DEFAULT;
            // Preserve behavior for decoded separators inside a segment.
            String decoded = elements.stream()
                .map(element -> element instanceof PathSegment segment ? segment.valueToMatch() : element.value())
                .collect(Collectors.joining());
            return decoded.startsWith("/api/") ? classify(decoded.substring(5)) : DEFAULT;
        }

        private static Group classify(String namespace) {
            int separator = namespace.indexOf('/');
            String name = separator < 0 ? namespace : namespace.substring(0, separator);
            return switch (name) {
                case "auth" -> AUTHENTICATION;
                case "admin", "platform", "brand", "audit" -> ADMINISTRATION;
                default -> DEFAULT;
            };
        }
    }
}

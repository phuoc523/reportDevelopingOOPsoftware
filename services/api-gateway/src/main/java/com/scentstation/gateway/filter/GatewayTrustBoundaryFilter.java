package com.scentstation.gateway.filter;

import com.scentstation.gateway.exception.GatewayErrorResponse;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** Removes untrusted caller-supplied identity metadata before proxying. */
@Component
public class GatewayTrustBoundaryFilter implements GlobalFilter, Ordered {
    private static final Logger ACCESS = LoggerFactory.getLogger("scentstation.gateway.access");
    private static final Set<String> RESERVED = Set.of(
        "x-tenant-id", "x-user-id", "x-role", "x-roles", "x-permissions",
        "x-internal-service-key", "x-request-id", "x-correlation-id",
        "x-brand-id", "x-location-id", "x-machine-id", "x-device-id",
        "x-scope", "x-scopes");

    @Override
    public int getOrder() { return Ordered.HIGHEST_PRECEDENCE; }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String path = exchange.getRequest().getPath().value();
        String requestId = UUID.randomUUID().toString();
        var response = exchange.getResponse();
        response.getHeaders().set("X-Request-Id", requestId);
        long started = System.nanoTime();
        response.beforeCommit(() -> {
            Route route = exchange.getAttribute(ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR);
            var status = response.getStatusCode();
            ACCESS.info("requestId={} method={} route={} status={} durationMs={}", requestId,
                exchange.getRequest().getMethod(), route == null ? "-" : route.getId(),
                status == null ? 200 : status.value(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            return Mono.empty();
        });
        // Never proxy internal APIs through the public Gateway.
        for (String segment : path.split("/")) {
            if ("internal".equalsIgnoreCase(segment)) {
                return GatewayErrorResponse.write(exchange, HttpStatus.FORBIDDEN, "FORBIDDEN");
            }
        }
        // Spring Security exposes read-only request headers after firewall validation.
        var sanitizedHeaders = new HttpHeaders();
        exchange.getRequest().getHeaders().forEach((name, values) -> {
            String lower = name.toLowerCase(Locale.ROOT);
            if (!RESERVED.contains(lower) && !lower.startsWith("x-verified-")
                    && !lower.startsWith("x-internal-") && !lower.startsWith("x-authenticated-")) {
                sanitizedHeaders.put(name, List.copyOf(values));
            }
        });
        sanitizedHeaders.set("X-Request-Id", requestId);
        var sanitizedRequest = new ServerHttpRequestDecorator(exchange.getRequest()) {
            @Override
            public HttpHeaders getHeaders() {
                return HttpHeaders.readOnlyHttpHeaders(sanitizedHeaders);
            }
        };
        return chain.filter(exchange.mutate().request(sanitizedRequest).build());
    }
}

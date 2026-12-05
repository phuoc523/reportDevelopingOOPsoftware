package com.scentstation.gateway;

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
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** Removes untrusted caller-supplied identity metadata before proxying. */
@Component
// TV1 [P1-08] Realization của các interface lọc Gateway; bảo vệ ranh giới tin cậy, không trực tiếp sở hữu dữ liệu nghiệp vụ.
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
                exchange.getResponse().setStatusCode(HttpStatus.FORBIDDEN);
                return exchange.getResponse().setComplete();
            }
        }
        var sanitizedRequest = exchange.getRequest().mutate().headers(headers -> {
            for (String name : Set.copyOf(headers.keySet())) {
                String lower = name.toLowerCase(Locale.ROOT);
                if (RESERVED.contains(lower) || lower.startsWith("x-verified-")
                    || lower.startsWith("x-internal-") || lower.startsWith("x-authenticated-")) {
                    headers.remove(name);
                }
            }
            headers.set("X-Request-Id", requestId);
        }).build();
        return chain.filter(exchange.mutate().request(sanitizedRequest).build());
    }
}

package com.scentstation.gateway.exception;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** Writes a consistent JSON error envelope for Gateway-originated rejections. */
public final class GatewayErrorResponse {
    private GatewayErrorResponse() {}

    public static Mono<Void> write(ServerWebExchange exchange, HttpStatus status, String code) {
        var response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        String requestId = response.getHeaders().getFirst("X-Request-Id");
        String json = "{\"timestamp\":\"" + Instant.now() + "\",\"status\":" + status.value()
                + ",\"code\":\"" + code + "\",\"error\":\"" + status.getReasonPhrase() + "\""
                + (requestId == null || !requestId.matches("[0-9a-f-]{36}") ? "" : ",\"requestId\":\"" + requestId + "\"")
                + "}";
        return response.writeWith(Mono.just(response.bufferFactory().wrap(json.getBytes(StandardCharsets.UTF_8))));
    }
}

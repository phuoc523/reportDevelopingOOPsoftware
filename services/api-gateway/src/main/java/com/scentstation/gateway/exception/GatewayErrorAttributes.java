package com.scentstation.gateway.exception;

import java.util.Map;
import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.boot.web.reactive.error.DefaultErrorAttributes;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.server.ServerRequest;

@Component
public class GatewayErrorAttributes extends DefaultErrorAttributes {
    @Override
    public Map<String, Object> getErrorAttributes(ServerRequest request, ErrorAttributeOptions options) {
        Map<String, Object> body = super.getErrorAttributes(request, options);
        HttpStatus status = HttpStatus.resolve((int) body.get("status"));
        body.put("code", status == null ? "REQUEST_FAILED" : status.name());
        String requestId = request.exchange().getResponse().getHeaders().getFirst("X-Request-Id");
        if (requestId != null) body.put("requestId", requestId);
        return body;
    }
}

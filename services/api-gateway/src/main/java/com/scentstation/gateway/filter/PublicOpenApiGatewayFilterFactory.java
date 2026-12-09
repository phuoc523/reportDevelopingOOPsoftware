package com.scentstation.gateway.filter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Arrays;
import java.util.Iterator;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.cloud.gateway.filter.factory.rewrite.ModifyResponseBodyGatewayFilterFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

@Component
public class PublicOpenApiGatewayFilterFactory
        extends AbstractGatewayFilterFactory<
            PublicOpenApiGatewayFilterFactory.Config> {

    private final ModifyResponseBodyGatewayFilterFactory delegate;
    private final ObjectMapper mapper;

    public PublicOpenApiGatewayFilterFactory(
            ModifyResponseBodyGatewayFilterFactory delegate,
            ObjectMapper mapper) {
        super(Config.class);
        this.delegate = delegate;
        this.mapper = mapper;
    }

    @Override
    public GatewayFilter apply(Config config) {
        return delegate.apply(c -> c.setRewriteFunction(
                String.class, String.class, (exchange, body) -> {
                    var response = exchange.getResponse();
                    var status = response.getStatusCode();

                    if (status != null && !status.is2xxSuccessful()) {
                        return Mono.justOrEmpty(body);
                    }

                    return Mono.fromCallable(() -> {
                        String filtered = sanitize(body, mapper);
                        response.getHeaders().remove("ETag");
                        response.getHeaders().remove("Content-MD5");
                        response.getHeaders().remove("Digest");
                        return filtered;
                    });
                }));
    }

    public static String sanitize(String body, ObjectMapper mapper) {
        try {
            if (body == null || body.isBlank()) {
                throw new IllegalArgumentException("Empty OpenAPI");
            }

            JsonNode root = mapper.readTree(body);

            if (root == null || !root.isObject()
                    || !(root.get("paths") instanceof ObjectNode paths)) {
                throw new IllegalArgumentException("Invalid OpenAPI");
            }

            Iterator<String> names = paths.fieldNames();

            while (names.hasNext()) {
                String path = names.next();

                boolean internal = Arrays.stream(path.split("/"))
                        .anyMatch("internal"::equalsIgnoreCase);

                if (internal) {
                    names.remove();
                }
            }

            return mapper.writeValueAsString(root);
        } catch (Exception ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Invalid upstream OpenAPI document");
        }
    }

    public static class Config {
    }
}
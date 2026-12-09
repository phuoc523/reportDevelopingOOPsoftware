package com.scentstation.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scentstation.gateway.filter.PublicOpenApiGatewayFilterFactory;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

class PublicOpenApiGatewayFilterTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void removesInternalPathsAndPreservesPublicPaths() throws Exception {
        String input = """
            {
              "openapi": "3.0.3",
              "info": {"title": "Test API", "version": "1"},
              "paths": {
                "/internal/auth/introspect": {},
                "/api/reporting/internal/transactions": {},
                "/api/reporting/INTERNAL/sync": {},
                "/api/reporting/summary": {},
                "/api/internalized": {}
              }
            }
            """;

        var result = mapper.readTree(
                PublicOpenApiGatewayFilterFactory.sanitize(input, mapper));

        var paths = result.get("paths");

        assertEquals(2, paths.size());
        assertTrue(paths.has("/api/reporting/summary"));
        assertTrue(paths.has("/api/internalized"));
        assertEquals("3.0.3", result.get("openapi").asText());
        assertEquals("Test API", result.get("info").get("title").asText());
    }

    @Test
    void rejectsMalformedOpenApi() {
        assertThrows(ResponseStatusException.class,
                () -> PublicOpenApiGatewayFilterFactory.sanitize(
                        "invalid-json", mapper));
    }

    @Test
    void rejectsMissingPaths() {
        assertThrows(ResponseStatusException.class,
                () -> PublicOpenApiGatewayFilterFactory.sanitize(
                        "{\"openapi\":\"3.0.3\"}", mapper));
    }

    @Test
    void rejectsEmptyBody() {
        assertThrows(ResponseStatusException.class,
                () -> PublicOpenApiGatewayFilterFactory.sanitize(
                        null, mapper));
    }

    @Test
    void preservesEmptyPaths() throws Exception {
        var result = mapper.readTree(
                PublicOpenApiGatewayFilterFactory.sanitize(
                        "{\"openapi\":\"3.0.3\",\"paths\":{}}", mapper));

        assertEquals(0, result.get("paths").size());
    }
}
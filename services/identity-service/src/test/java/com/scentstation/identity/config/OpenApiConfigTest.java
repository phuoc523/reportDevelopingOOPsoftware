package com.scentstation.identity.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.scentstation.identity.controller.AuthController;
import com.scentstation.identity.dto.request.LoginRequest;
import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.Operation;
import org.junit.jupiter.api.Test;

class OpenApiConfigTest {
    @Test
    void usesRelativeServerUrlSoSwaggerRequestsGoThroughTheGatewayOrigin() {
        OpenAPIDefinition definition = OpenApiConfig.class.getAnnotation(OpenAPIDefinition.class);

        assertThat(definition).isNotNull();
        assertThat(definition.servers()).hasSize(1);
        assertThat(definition.servers()[0].url()).isEqualTo("/");
    }

    @Test
    void documentsLoginWithoutBearerAuthentication() throws NoSuchMethodException {
        Operation operation = AuthController.class
                .getMethod("login", LoginRequest.class)
                .getAnnotation(Operation.class);

        assertThat(operation).isNotNull();
        assertThat(operation.security()).isEmpty();
    }
}

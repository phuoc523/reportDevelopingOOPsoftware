package com.scentstation.identity.config;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Info;
import org.springframework.context.annotation.Configuration;

@Configuration
@OpenAPIDefinition(info = @Info(
        title = "ScentStation Identity Service API",
        version = "v1",
        description = "Authentication, account, tenant, and authorization APIs."
))
public class OpenApiConfig {
}

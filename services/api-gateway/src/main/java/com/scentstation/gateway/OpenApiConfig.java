package com.scentstation.gateway;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Info;
import org.springframework.context.annotation.Configuration;

@Configuration
@OpenAPIDefinition(info = @Info(
        title = "ScentStation API Gateway",
        version = "v1",
        description = "Swagger UI tổng hợp OpenAPI của các service qua API Gateway."
))
public class OpenApiConfig {
}

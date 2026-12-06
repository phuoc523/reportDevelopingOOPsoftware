package com.scentstation.config;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Info;
import org.springframework.context.annotation.Configuration;

@Configuration
@OpenAPIDefinition(info = @Info(
        title = "ScentStation Machine Service API",
        version = "v1",
        description = "Machine, location, operating-hours, and maintenance APIs."
))
public class OpenApiConfig {
}

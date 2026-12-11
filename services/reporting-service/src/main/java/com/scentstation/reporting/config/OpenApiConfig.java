package com.scentstation.reporting.config;

import java.util.List;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    private static final String BEARER_AUTH = "BearerAuth";
    private static final String INTERNAL_API_KEY = "InternalApiKey";

    @Bean
    OpenAPI reportingOpenApi() {
        return new OpenAPI()
                .servers(List.of(new Server().url("/")))
                .info(new Info()
                        .title("ScentStation Reporting Service API")
                        .version("1.0.0")
                        .description("Swagger UI cho Reporting Service. Dùng BearerAuth (JWT) cho các API GET báo cáo và X-Internal-Api-Key cho các API POST đồng bộ nội bộ."))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_AUTH))
                .components(new Components()
                        .addSecuritySchemes(BEARER_AUTH, new SecurityScheme()
                                .name("Authorization")
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("Dán JWT token lấy từ POST /api/auth/login (không cần gõ chữ 'Bearer ')."))
                        .addSecuritySchemes(INTERNAL_API_KEY, new SecurityScheme()
                                .name("X-Internal-Api-Key")
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.HEADER)
                                .description("Giá trị REPORTING_SYNC_API_KEY cho các endpoint POST /api/reporting/internal/**.")));
    }
}

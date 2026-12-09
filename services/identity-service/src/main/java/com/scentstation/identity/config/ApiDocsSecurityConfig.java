package com.scentstation.identity.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import java.util.Map;
import java.util.Set;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
class ApiDocsSecurityConfig {
    private static final String BEARER_SCHEME = "bearerAuth";
    private static final Map<PathItem.HttpMethod, Set<String>> PUBLIC_OPERATIONS = Map.of(
        PathItem.HttpMethod.GET, Set.of("/api/auth/health", "/api/auth/tenants"),
        PathItem.HttpMethod.POST, Set.of("/api/auth/login", "/api/auth/register",
            "/api/auth/register-staff", "/api/auth/register-staff-account"));

    @Bean
    OpenAPI identityOpenApi() {
        return new OpenAPI().addServersItem(new Server().url("/"))
                .components(new Components().addSecuritySchemes(BEARER_SCHEME,
                    new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")));
    }

    @Bean
    OpenApiCustomizer identityDocumentationAuthorization() {
        return api -> api.getPaths().forEach((path, item) ->
            item.readOperationsMap().forEach((method, operation) -> {
                if (!PUBLIC_OPERATIONS.getOrDefault(method, Set.of()).contains(path)) {
                    operation.addSecurityItem(new SecurityRequirement().addList(BEARER_SCHEME));
                }
            }));
    }

    @Bean
    @Order(1)
    SecurityFilterChain identityApiDocs(HttpSecurity http,
            @Value("${tv1.docs.username:}") String username,
            @Value("${tv1.docs.password-hash:}") String passwordHash) throws Exception {
        var users = new InMemoryUserDetailsManager();
        if (!username.isBlank() && !passwordHash.isBlank()) {
            users.createUser(User.withUsername(username).password(passwordHash).roles("API_DOCS").build());
        }
        var provider = new DaoAuthenticationProvider();
        provider.setUserDetailsService(users);
        provider.setPasswordEncoder(new BCryptPasswordEncoder());
        return http.securityMatcher("/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs", "/v3/api-docs/**", "/v3/api-docs.yaml")
                .authenticationProvider(provider)
                .sessionManagement(it -> it.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(it -> it.anyRequest().hasRole("API_DOCS"))
                .httpBasic(Customizer.withDefaults())
                .build();
    }
}

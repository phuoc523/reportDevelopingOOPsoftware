package com.scentstation.gateway.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.UserDetailsRepositoryReactiveAuthenticationManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.userdetails.MapReactiveUserDetailsService;
import org.springframework.security.core.userdetails.ReactiveUserDetailsService;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers;
import reactor.core.publisher.Mono;

@Configuration
@EnableWebFluxSecurity
class ApiDocsSecurityConfig {
    @Bean
    SecurityWebFilterChain gatewayApiDocs(ServerHttpSecurity http,
            @Value("${tv1.docs.username:}") String username,
            @Value("${tv1.docs.password-hash:}") String passwordHash) {
        ReactiveUserDetailsService users = username.isBlank() || passwordHash.isBlank()
                ? ignored -> Mono.empty()
                : new MapReactiveUserDetailsService(User.withUsername(username)
                        .password(passwordHash).roles("API_DOCS").build());
        var authentication = new UserDetailsRepositoryReactiveAuthenticationManager(users);
        authentication.setPasswordEncoder(new BCryptPasswordEncoder());
        return http.securityMatcher(ServerWebExchangeMatchers.pathMatchers(
                    "/swagger-ui.html", "/swagger-ui/**", "/webjars/swagger-ui/**",
                    "/v3/api-docs", "/v3/api-docs/**", "/v3/api-docs.yaml", "/openapi/**"))
                .authenticationManager(authentication)
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .authorizeExchange(it -> it.anyExchange().hasRole("API_DOCS"))
                .httpBasic(Customizer.withDefaults())
                .build();
    }
}

package com.scentstation.gateway.config;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import com.scentstation.gateway.security.TrustedRateLimitIdentityResolver;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers;
import reactor.core.publisher.Mono;

@Configuration
class ManagementSecurityConfig {
    private final byte[] scrapeAuthorization;

    private static byte[] scrapeAuthorization(String key) {
        if (key.isBlank()) return new byte[0];
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(("scentstation:tv1:prometheus:" + key).getBytes(UTF_8));
            return ("Bearer " + HexFormat.of().formatHex(hash)).getBytes(UTF_8);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is required", ex);
        }
    }

    private boolean isScraper(String value) {
        return scrapeAuthorization.length != 0 && value != null
                && MessageDigest.isEqual(scrapeAuthorization, value.getBytes(UTF_8));
    }

    ManagementSecurityConfig(@Value("${gateway.rate-limit.internal-service-key:}") String key) {
        scrapeAuthorization = scrapeAuthorization(key);
    }

    @Bean
    @Order(0)
    SecurityWebFilterChain gatewayManagement(ServerHttpSecurity http, TrustedRateLimitIdentityResolver identity) {
        return http.securityMatcher(ServerWebExchangeMatchers.pathMatchers("/actuator", "/actuator/**"))
                .authorizeExchange(it -> it
                        .pathMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll()
                        .pathMatchers(HttpMethod.GET, "/actuator/info", "/actuator/prometheus")
                        .access((authentication, context) -> {
                            String header = context.getExchange().getRequest().getHeaders()
                                    .getFirst(HttpHeaders.AUTHORIZATION);
                            return isScraper(header)
                                    ? Mono.just(new AuthorizationDecision(true))
                                    : identity.isPlatformOperator(header).map(AuthorizationDecision::new);
                        })
                        .anyExchange().denyAll())
                .build();
    }
}

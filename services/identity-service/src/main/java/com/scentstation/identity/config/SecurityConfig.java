package com.scentstation.identity.config;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import com.scentstation.identity.security.jwt.JwtAuthenticationFilter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authorization.AuthorizationDecision;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {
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

    public SecurityConfig(@Value("${security.internal.service-key:}") String key) {
        scrapeAuthorization = scrapeAuthorization(key);
    }

    @Bean
    PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(); }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, JwtAuthenticationFilter jwtFilter) throws Exception {
        http
            .csrf(csrf -> csrf.disable())
            .cors(Customizer.withDefaults())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .exceptionHandling(ex -> ex.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/register-staff", "/api/auth/register-staff-account", "/api/auth/login").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/auth/health", "/api/auth/tenants").permitAll()
                .requestMatchers(HttpMethod.GET, "/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs", "/v3/api-docs/**").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/auth/change-password", "/api/auth/change-username", "/api/auth/staff-role-request").authenticated()
                .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll()
                .requestMatchers(HttpMethod.GET, "/actuator/info", "/actuator/prometheus")
                .access((authentication, context) -> new AuthorizationDecision(
                    isScraper(context.getRequest().getHeader(HttpHeaders.AUTHORIZATION))
                    || authentication.get().getAuthorities().stream()
                        .anyMatch(authority -> "ROLE_PLATFORM_SUPER_ADMIN".equals(authority.getAuthority()))))
                .requestMatchers("/error").permitAll()
                .requestMatchers(HttpMethod.POST, "/internal/notifications/authorize-service").permitAll()
                .requestMatchers(HttpMethod.POST, "/internal/notifications/resolve-recipients").permitAll()
                .requestMatchers(HttpMethod.POST, "/internal/notifications/resolve-role-recipients").permitAll()
                .requestMatchers(HttpMethod.POST, "/internal/notifications/authorize-user").authenticated()
                .requestMatchers(HttpMethod.POST, "/internal/auth/introspect").authenticated()
                .requestMatchers(HttpMethod.POST, "/api/auth/logout").authenticated()
                .requestMatchers(HttpMethod.GET, "/api/auth/me").authenticated()
                .requestMatchers(HttpMethod.GET, "/api/audit/recent", "/api/audit/search").authenticated()
                .requestMatchers("/api/platform/**").hasRole("PLATFORM_SUPER_ADMIN")
                // Brand controllers enforce fine-grained permissions with @PreAuthorize/service checks.
                .requestMatchers("/api/brand/**").authenticated()
                // Legacy ADMIN/STAFF values are retained for old records only.
                // They must not authorize privileged endpoints implicitly.
                .requestMatchers("/api/admin/**").hasAnyRole("PLATFORM_SUPER_ADMIN", "BRAND_ADMIN")
                .requestMatchers("/api/staff/**").hasAnyRole("PLATFORM_SUPER_ADMIN", "BRAND_ADMIN",
                    "OPERATIONS_MANAGER", "TECHNICIAN", "INVENTORY_STAFF")
                .requestMatchers("/api/customer/**").hasAnyRole("CUSTOMER", "PLATFORM_SUPER_ADMIN")
                // Fail closed. Add explicit routes and method-level checks for new Identity APIs.
                .anyRequest().denyAll())
            .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}

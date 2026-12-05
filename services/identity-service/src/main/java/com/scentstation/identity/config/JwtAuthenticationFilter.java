package com.scentstation.identity.config;

import com.scentstation.identity.rbac.AccountPrincipal;
import com.scentstation.identity.entity.User;
import com.scentstation.identity.repository.UserRepository;
import com.scentstation.identity.service.JwtService;
import com.scentstation.identity.tenant.Tenant;
import com.scentstation.identity.tenant.TenantRepository;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
// TV1 [P1-03/P1-05/P1-08] Inheritance: kế thừa OncePerRequestFilter; phụ thuộc JwtService, UserRepository, TenantRepository để xác thực.
public class JwtAuthenticationFilter extends OncePerRequestFilter {
    private final JwtService jwtService;
    private final UserRepository users;
    private final TenantRepository tenants;
    @Autowired(required = false)
    private ObservationRegistry observations = ObservationRegistry.NOOP;

    public JwtAuthenticationFilter(JwtService jwtService, UserRepository users, TenantRepository tenants) {
        this.jwtService = jwtService; this.users = users; this.tenants = tenants;
    }

    private boolean permittedTenant(User user) {
        // Public kiosk customers may have no tenant. Assigned staff must not
        // keep using JWTs issued before their tenant was suspended.
        if (user.getTenantId() == null) return true;
        return tenants.findStatusById(user.getTenantId()).orElse(null) == Tenant.Status.ACTIVE;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
        FilterChain chain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")
            && SecurityContextHolder.getContext().getAuthentication() == null) {
            try {
                Observation.createNotStarted("identity.jwt.verify", observations)
                    .observe(() -> authenticate(header.substring(7)));
            } catch (RuntimeException ex) {
                SecurityContextHolder.clearContext();
            }
        }
        chain.doFilter(request, response);
    }

    private void authenticate(String token) {
        var session = jwtService.readSession(token);
        String username = session.username();
        if (session.userId() <= 0 || session.tokenVersion() < 0 || username == null || username.isBlank()) return;
        users.findByUsername(username)
            .filter(user -> Long.valueOf(session.userId()).equals(user.getId())
                && user.isActive() && !user.isLocked() && user.getTokenVersion() == session.tokenVersion()
                && permittedTenant(user))
            .ifPresent(user -> {
                AccountPrincipal actor = AccountPrincipal.from(user);
                var authorities = actor.roles().stream()
                    .map(role -> new SimpleGrantedAuthority("ROLE_" + role.name())).toList();
                SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(actor, null, authorities));
            });
    }
}

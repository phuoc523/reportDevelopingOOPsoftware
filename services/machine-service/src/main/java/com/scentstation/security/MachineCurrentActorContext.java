package com.scentstation.security;

import com.scentstation.integration.identity.client.IdentityIntrospectionClient;
import com.scentstation.integration.identity.dto.IdentityPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.context.annotation.RequestScope;
import org.springframework.web.server.ResponseStatusException;

@Component
@RequestScope
public class MachineCurrentActorContext {
    private final HttpServletRequest request;
    private final IdentityIntrospectionClient identity;
    private final Environment environment;
    private final boolean localSwaggerAuthEnabled;
    private IdentityPrincipal principal;

    public MachineCurrentActorContext(HttpServletRequest request, IdentityIntrospectionClient identity,
                                      Environment environment,
                                      @Value("${machine.auth.local-swagger.enabled:false}")
                                      boolean localSwaggerAuthEnabled) {
        this.request = request;
        this.identity = identity;
        this.environment = environment;
        this.localSwaggerAuthEnabled = localSwaggerAuthEnabled;
    }

    public IdentityPrincipal principal() {
        if (principal == null) {
            String authorization = request.getHeader("Authorization");
            if (authorization == null || authorization.isBlank()) {
                if (localSwaggerAuthEnabled && environment.acceptsProfiles(Profiles.of("local"))) {
                    principal = localSwaggerPrincipal();
                    return principal;
                }
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Bearer token required");
            }
            if (!authorization.startsWith("Bearer ")
                    || authorization.length() <= 7 || authorization.length() > 8192) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Bearer token required");
            }
            principal = identity.introspect(authorization.substring(7));
        }
        return principal;
    }

    private static IdentityPrincipal localSwaggerPrincipal() {
        return new IdentityPrincipal(1L, "local-swagger-platform-admin", null,
                Set.of("PLATFORM_SUPER_ADMIN"),
                Set.of(MachineAuthorization.MACHINE_READ, MachineAuthorization.MACHINE_CONFIGURE),
                Set.of(), Set.of());
    }
}

package com.scentstation.reporting.security;

import com.scentstation.reporting.dto.integration.IdentityActor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ReportingTenantScopeTest {

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void machineRestrictedActorMustSelectAnAssignedMachine() {
        authenticate(new IdentityActor(7L, "operator", 12L,
                Set.of("OPERATIONS_MANAGER"), Set.of("REPORT_READ"), Set.of(), Set.of(9101L)));

        assertEquals("12", ReportingTenantScope.resolve(12L, "9101"));
        assertThrows(ResponseStatusException.class,
                () -> ReportingTenantScope.resolve(12L, null));
        assertThrows(ResponseStatusException.class,
                () -> ReportingTenantScope.resolve(12L, "9999"));
    }

    @Test
    void platformActorMayQueryAcrossMachines() {
        authenticate(new IdentityActor(1L, "platform", null,
                Set.of("PLATFORM_SUPER_ADMIN"), Set.of(), Set.of(), Set.of()));

        assertEquals("12", ReportingTenantScope.resolve(12L, null));
    }

    private static void authenticate(IdentityActor actor) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(actor, null, List.of()));
    }
}

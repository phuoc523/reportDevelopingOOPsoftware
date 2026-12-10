package com.scentstation.security;

import com.scentstation.repository.MachineRepository;
import com.scentstation.integration.identity.client.IdentityIntrospectionClient;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MachineCurrentActorContextTest {
    @Test
    void localProfileUsesLimitedPlatformActorWithoutBearerToken() {
        var environment = new MockEnvironment();
        environment.setActiveProfiles("local");
        var context = new MachineCurrentActorContext(
                new MockHttpServletRequest(),
                mock(IdentityIntrospectionClient.class),
                environment,
                true);

        var actor = context.principal();

        assertNull(actor.tenantId());
        assertTrue(actor.roles().contains("PLATFORM_SUPER_ADMIN"));
        assertTrue(actor.grants().contains(MachineAuthorization.MACHINE_READ));
        assertTrue(actor.grants().contains(MachineAuthorization.MACHINE_CONFIGURE));
        assertFalse(actor.grants().contains(MachineAuthorization.MACHINE_CONTROL));
    }

    @Test
    void localPlatformSearchRequiresAndUsesTheRequestedTenant() {
        var environment = new MockEnvironment();
        environment.setActiveProfiles("local");
        var actor = new MachineCurrentActorContext(
                new MockHttpServletRequest(),
                mock(IdentityIntrospectionClient.class),
                environment,
                true).principal();
        var machines = mock(MachineRepository.class);
        when(machines.findAllByTenantIdOrderByIdAsc("7")).thenReturn(List.of());
        var authorization = new MachineAuthorization(machines);

        assertEquals("7", authorization.requireTenant(actor, "007"));
        assertTrue(authorization.listMachines(actor, MachineAuthorization.MACHINE_READ, "007").isEmpty());

        verify(machines).findAllByTenantIdOrderByIdAsc("7");
    }

    @Test
    void localBypassDoesNotApplyOutsideLocalProfile() {
        var environment = new MockEnvironment();
        environment.setActiveProfiles("test");
        var context = new MachineCurrentActorContext(
                new MockHttpServletRequest(),
                mock(IdentityIntrospectionClient.class),
                environment,
                true);

        ResponseStatusException exception =
                assertThrows(ResponseStatusException.class, context::principal);

        assertEquals(401, exception.getStatusCode().value());
    }
}

package com.scentstation.reporting.service;

import com.scentstation.reporting.client.MachineSnapshotClient;
import com.scentstation.reporting.dto.integration.IdentityActor;
import com.scentstation.reporting.dto.integration.MachineSnapshot;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ReportingMachineScopeServiceTest {

    private final MachineSnapshotClient machines = mock(MachineSnapshotClient.class);
    private final ReportingMachineScopeService service = new ReportingMachineScopeService(machines);

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void locationIsResolvedToAllMachinesAtThatLocation() {
        authenticate(new IdentityActor(3L, "brand.admin", 12L,
                Set.of("BRAND_ADMIN"), Set.of("REPORT_READ"), Set.of(), Set.of()));
        when(machines.listMachines("12")).thenReturn(List.of(
                machine(9101L, "101"), machine(9102L, "101"), machine(9103L, "102")));

        var scope = service.resolve(12L, null, List.of(), "101");

        assertEquals("12", scope.tenantId());
        assertEquals(List.of("9101", "9102"), scope.machineIds());
    }

    @Test
    void multipleAssignedMachinesAreAcceptedAsOneFinancialScope() {
        authenticate(new IdentityActor(7L, "operator", 12L,
                Set.of("OPERATIONS_MANAGER"), Set.of("REPORT_READ"), Set.of(), Set.of(9101L, 9102L)));
        when(machines.listMachines("12")).thenReturn(List.of(
                machine(9101L, "101"), machine(9102L, "101"), machine(9103L, "102")));

        var scope = service.resolve(12L, null, List.of("9101", "9102"), null);

        assertEquals(Set.of("9101", "9102"), Set.copyOf(scope.machineIds()));
    }

    @Test
    void inaccessibleMachineCannotBeAddedToAGroup() {
        authenticate(new IdentityActor(7L, "operator", 12L,
                Set.of("OPERATIONS_MANAGER"), Set.of("REPORT_READ"), Set.of(), Set.of(9101L)));
        when(machines.listMachines("12")).thenReturn(List.of(machine(9101L, "101"), machine(9102L, "101")));

        assertThrows(ResponseStatusException.class,
                () -> service.resolve(12L, null, List.of("9101", "9102"), null));
    }

    @Test
    void platformAdminSelectingTenantWithoutMachineFilterDoesNotCallMachineService() {
        authenticate(new IdentityActor(1L, "platform.admin", null,
                Set.of("PLATFORM_SUPER_ADMIN"), Set.of("PLATFORM_REPORT_READ", "REPORT_READ"), Set.of(), Set.of()));

        var scope = service.resolve(9102L, null, List.of(), null);

        assertEquals("9102", scope.tenantId());
        assertEquals(List.of(), scope.machineIds());
    }

    private static MachineSnapshot machine(Long id, String locationId) {
        return new MachineSnapshot(id, "SER-" + id, "12", locationId, "Kiosk " + id, "ONLINE");
    }

    private static void authenticate(IdentityActor actor) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(actor, null, List.of()));
    }
}

package com.scentstation.identity.security.rbac;

import com.scentstation.identity.entity.Role;
import com.scentstation.identity.entity.User;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RolePermissionsTest {
    @Test
    void effectiveGrantUnionAgreesWithSinglePermissionChecks() {
        var roles = Role.values();
        for (int mask = 0; mask < (1 << roles.length); mask++) {
            var assigned = java.util.EnumSet.noneOf(Role.class);
            for (int i = 0; i < roles.length; i++) {
                if ((mask & (1 << i)) != 0) assigned.add(roles[i]);
            }
            for (Set<Permission> grants : java.util.List.of(Set.<Permission>of(),
                Set.of(Permission.MACHINE_CONFIGURE, Permission.REFUND_APPROVE, Permission.TENANT_MANAGE, Permission.MACHINE_MAINTENANCE_CONTROL))) {
                var effective = RolePermissions.effectivePermissions(assigned, grants);
                for (var permission : Permission.values()) {
                    assertEquals(RolePermissions.allowed(assigned, grants, permission), effective.contains(permission));
                }
            }
        }
    }
    @Test
    void machineMaintenanceIsRoleControlledAndNotDelegable() {
        var permission = Permission.MACHINE_MAINTENANCE_CONTROL;
        for (Role role : Role.values()) {
            boolean eligible = role == Role.OPERATIONS_MANAGER || role == Role.TECHNICIAN;
            assertEquals(eligible, RolePermissions.allowed(Set.of(role), Set.of(permission), permission), role.name());
            assertEquals(eligible, RolePermissions.effectivePermissions(Set.of(role), Set.of(permission)).contains(permission), role.name());
        }
        assertFalse(RolePermissions.allowed(Set.of(Role.PLATFORM_SUPER_ADMIN, Role.TECHNICIAN), Set.of(), permission));
        assertFalse(RolePermissions.mayBrandDelegate(permission));
    }

    @Test
    void machineMaintenanceGrantRequiresTenantAndTechnicianMachineAssignment() {
        User technician = new User("tech", "tech@example.com", "hash", "Tech", Role.TECHNICIAN);
        technician.setLocationIds(Set.of(2L));
        technician.setMachineIds(Set.of(3L));
        assertFalse(AccountPrincipal.from(technician).grants().contains(Permission.MACHINE_MAINTENANCE_CONTROL));
        technician.setTenantId(9L);
        assertTrue(AccountPrincipal.from(technician).grants().contains(Permission.MACHINE_MAINTENANCE_CONTROL));
        assertEquals(Set.of(3L), AccountPrincipal.from(technician).machineIds());
        assertEquals(Set.of(2L), AccountPrincipal.from(technician).locationIds());
        technician.setMachineIds(Set.of());
        assertFalse(AccountPrincipal.from(technician).grants().contains(Permission.MACHINE_MAINTENANCE_CONTROL));
    }

    @Test
    void pendingStaffHasNoEffectiveOperationalRoleGrantsOrScopes() {
        User user = new User("staff", "staff@example.com", "hash", "Staff", Role.OPERATIONS_MANAGER);
        user.setTenantId(9L);
        user.setPermissionGrants(Set.of(Permission.REPORT_READ));
        user.setLocationIds(Set.of(2L));
        user.setMachineIds(Set.of(3L));
        user.setPendingApproval(true);

        var actor = AccountPrincipal.from(user);
        assertEquals(Set.of(), actor.roles());
        assertTrue(actor.grants().isEmpty());
        assertTrue(actor.locationIds().isEmpty());
        assertTrue(actor.machineIds().isEmpty());
        assertFalse(RolePermissions.allowed(actor.roles(), actor.grants(), Permission.MACHINE_CONTROL));

        long pendingVersion = user.getTokenVersion();
        user.setPendingApproval(false);
        assertTrue(user.getTokenVersion() > pendingVersion);
        assertTrue(AccountPrincipal.from(user).grants().contains(Permission.MACHINE_CONTROL));
    }
    @Test
    void effectivePermissionsProjectsRoleMatrixForDownstreamServices() {
        Set<Permission> brandAdmin = RolePermissions.effectivePermissions(
                Set.of(Role.BRAND_ADMIN), Set.of()
        );
        assertTrue(brandAdmin.contains(Permission.CATALOG_READ));
        assertTrue(brandAdmin.contains(Permission.CATALOG_MANAGE));
        assertTrue(brandAdmin.contains(Permission.CAMPAIGN_MANAGE));

    }
    @Test void platformMayManageTenants() {
        assertTrue(RolePermissions.allowed(Set.of(Role.PLATFORM_SUPER_ADMIN), Set.of(), Permission.TENANT_MANAGE));
    }
    @Test void brandMayNotManagePlatform() {
        assertFalse(RolePermissions.allowed(Set.of(Role.BRAND_ADMIN), Set.of(), Permission.TENANT_MANAGE));
    }
    @Test void sensitiveActionsRequireExplicitGrant() {
        assertFalse(RolePermissions.allowed(Set.of(Role.TECHNICIAN), Set.of(), Permission.DIAGNOSTIC_SPRAY));
        assertTrue(RolePermissions.allowed(Set.of(Role.TECHNICIAN), Set.of(Permission.DIAGNOSTIC_SPRAY), Permission.DIAGNOSTIC_SPRAY));
        assertFalse(RolePermissions.mayBrandDelegate(Permission.REFUND_APPROVE));
    }
    @Test void matrixHasExactlySixRolesAndThirtyEightPermissions() {
        assertEquals(6, Role.values().length);
        assertEquals(38, Permission.values().length);
        assertEquals(Set.of(Role.values()), RolePermissions.matrix().keySet());
        assertEquals(37, RolePermissions.matrix().get(Role.PLATFORM_SUPER_ADMIN).size());
        assertEquals(26, RolePermissions.matrix().get(Role.BRAND_ADMIN).size());
        assertEquals(15, RolePermissions.matrix().get(Role.OPERATIONS_MANAGER).size());
        assertEquals(7, RolePermissions.matrix().get(Role.TECHNICIAN).size());
        assertEquals(7, RolePermissions.matrix().get(Role.INVENTORY_STAFF).size());
        assertEquals(2, RolePermissions.matrix().get(Role.CUSTOMER).size());
    }

    @Test void highRiskPermissionsRequirePlatformDelegation() {
        for (Permission permission : Set.of(Permission.REFUND_APPROVE, Permission.INVENTORY_ADJUST,
                Permission.DIAGNOSTIC_SPRAY, Permission.DEVICE_ACCESS_REVOKE)) {
            assertFalse(RolePermissions.allowed(Set.of(Role.BRAND_ADMIN), Set.of(), permission));
            assertFalse(RolePermissions.mayBrandDelegate(permission));
        }
        assertTrue(RolePermissions.allowed(Set.of(Role.BRAND_ADMIN), Set.of(), Permission.MACHINE_CONFIGURE));
        assertFalse(RolePermissions.allowed(Set.of(Role.TECHNICIAN), Set.of(Permission.TENANT_MANAGE),
            Permission.TENANT_MANAGE));
    }
    @Test void unassignedAccountDoesNotImplyPlatformAdmin() {
        assertFalse(RolePermissions.allowed(Set.of(), Set.of(), Permission.TENANT_MANAGE));
    }
}

package com.scentstation.identity.rbac;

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
                Set.of(Permission.MACHINE_CONFIGURE, Permission.REFUND_APPROVE, Permission.TENANT_MANAGE))) {
                var effective = RolePermissions.effectivePermissions(assigned, grants);
                for (var permission : Permission.values()) {
                    assertEquals(RolePermissions.allowed(assigned, grants, permission), effective.contains(permission));
                }
            }
        }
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
        assertEquals(Set.of(Role.STAFF), actor.roles());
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
        assertTrue(RolePermissions.mayBrandDelegate(Permission.REFUND_APPROVE));
        assertTrue(RolePermissions.compatibleWithRoles(Permission.DIAGNOSTIC_SPRAY, Set.of(Role.TECHNICIAN)));
        assertFalse(RolePermissions.compatibleWithRoles(Permission.REFUND_APPROVE, Set.of(Role.TECHNICIAN)));
    }
    @Test void matrixCoversEveryRoleWithLeastPrivilegeDefaults() {
        assertEquals(8, Role.values().length);
        assertEquals(38, Permission.values().length);
        assertEquals(8, RolePermissions.matrix().size());
        assertEquals(20, RolePermissions.matrix().get(Role.PLATFORM_SUPER_ADMIN).size());
        assertEquals(20, RolePermissions.matrix().get(Role.BRAND_ADMIN).size());
        assertEquals(15, RolePermissions.matrix().get(Role.OPERATIONS_MANAGER).size());
        assertEquals(7, RolePermissions.matrix().get(Role.TECHNICIAN).size());
        assertEquals(7, RolePermissions.matrix().get(Role.INVENTORY_STAFF).size());
        assertEquals(2, RolePermissions.matrix().get(Role.CUSTOMER).size());
        assertTrue(RolePermissions.matrix().get(Role.ADMIN).isEmpty());
        assertTrue(RolePermissions.matrix().get(Role.STAFF).isEmpty());
    }

    @Test void highRiskPermissionsRequireCompatibleTenantStaffRole() {
        for (Permission permission : Set.of(Permission.REFUND_APPROVE, Permission.INVENTORY_ADJUST,
                Permission.DIAGNOSTIC_SPRAY, Permission.DEVICE_ACCESS_REVOKE)) {
            assertFalse(RolePermissions.allowed(Set.of(Role.BRAND_ADMIN), Set.of(), permission));
        }
        assertTrue(RolePermissions.mayBrandDelegate(Permission.REFUND_APPROVE));
        assertTrue(RolePermissions.mayBrandDelegate(Permission.INVENTORY_ADJUST));
        assertTrue(RolePermissions.mayBrandDelegate(Permission.DIAGNOSTIC_SPRAY));
        assertFalse(RolePermissions.mayBrandDelegate(Permission.DEVICE_ACCESS_REVOKE));
        assertTrue(RolePermissions.allowed(Set.of(Role.BRAND_ADMIN), Set.of(), Permission.MACHINE_CONFIGURE));
        assertFalse(RolePermissions.allowed(Set.of(Role.TECHNICIAN), Set.of(Permission.TENANT_MANAGE),
            Permission.TENANT_MANAGE));
    }
    @Test void legacyAdminDoesNotImplyPlatformAdmin() {
        assertFalse(RolePermissions.allowed(Set.of(Role.ADMIN), Set.of(), Permission.TENANT_MANAGE));
    }
}

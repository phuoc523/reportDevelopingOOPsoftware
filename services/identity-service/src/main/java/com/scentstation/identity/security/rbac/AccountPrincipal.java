package com.scentstation.identity.security.rbac;

import com.scentstation.identity.entity.User;
import com.scentstation.identity.entity.Role;
import java.util.Set;

public record AccountPrincipal(
    Long id,
    String username,
    Long tenantId,
    Set<Role> roles,
    Set<Permission> grants,
    Set<Long> locationIds,
    Set<Long> machineIds
) {
    public static AccountPrincipal from(User user) {
        Set<Role> roles = user.effectiveRoles();
        if (roles.isEmpty()) {
            return new AccountPrincipal(user.getId(), user.getUsername(), user.getTenantId(),
                Set.of(), Set.of(), Set.of(), Set.of());
        }
        Set<Permission> grants = RolePermissions.effectivePermissions(roles, user.getPermissionGrants());
        // Chỉ phát quyền bảo trì khi đã có tenant và kỹ thuật viên đã được gán máy.
        if (grants.contains(Permission.MACHINE_MAINTENANCE_CONTROL)
                && (user.getTenantId() == null
                    || (roles.contains(Role.TECHNICIAN) && user.getMachineIds().isEmpty()))) {
            var scopedGrants = java.util.EnumSet.copyOf(grants);
            scopedGrants.remove(Permission.MACHINE_MAINTENANCE_CONTROL);
            grants = Set.copyOf(scopedGrants);
        }
        return new AccountPrincipal(user.getId(), user.getUsername(), user.getTenantId(), roles,
            grants, user.getLocationIds(),
            user.getMachineIds());
    }
}

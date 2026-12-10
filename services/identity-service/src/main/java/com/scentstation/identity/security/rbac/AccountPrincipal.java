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
        return new AccountPrincipal(user.getId(), user.getUsername(), user.getTenantId(), roles,
            grants, user.getLocationIds(),
            user.getMachineIds());
    }
}

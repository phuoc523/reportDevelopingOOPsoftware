package com.scentstation.identity.rbac;

import com.scentstation.identity.entity.User;
import com.scentstation.identity.entity.Role;
import java.util.Set;

// TV1 [P1-03/P1-04/P1-05] Mô hình danh tính hiệu lực, không phải Entity DB.
public record AccountPrincipal(
    Long id,
    String username,
    Long tenantId,
    Set<Role> roles,
    Set<Permission> grants,
    Set<Long> locationIds,
    Set<Long> machineIds
) {
    // Dependency: dùng User và RolePermissions để tạo principal; chờ duyệt chỉ có STAFF, grant/scope rỗng.
    public static AccountPrincipal from(User user) {
        if (user.isPendingApproval()) {
            return new AccountPrincipal(user.getId(), user.getUsername(), user.getTenantId(),
                Set.of(Role.STAFF), Set.of(), Set.of(), Set.of());
        }
        Set<Role> roles = RolePermissions.effectiveRoles(user.getRoles(), user.getRole());
        Set<Permission> grants = RolePermissions.effectivePermissions(roles, user.getPermissionGrants());
        return new AccountPrincipal(user.getId(), user.getUsername(), user.getTenantId(), roles,
            grants, Set.copyOf(user.getLocationIds()),
            Set.copyOf(user.getMachineIds()));
    }
}

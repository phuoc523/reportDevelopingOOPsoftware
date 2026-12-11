package com.scentstation.identity.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.scentstation.identity.entity.AccountStatus;
import com.scentstation.identity.entity.Role;
import com.scentstation.identity.entity.User;
import com.scentstation.identity.security.rbac.Permission;
import java.util.Set;

public record AccountResponse(
    Long id, String username, String email, String fullName, Long tenantId,
    Set<Role> roles, Set<Permission> explicitGrants,
    Set<Long> locationIds, Set<Long> machineIds,
    boolean active, boolean locked, boolean pendingApproval
) {
    @JsonProperty("status")
    public AccountStatus status() {
        return AccountStatus.from(active, locked, pendingApproval, roles.isEmpty());
    }

    public static AccountResponse from(User u) {
        return new AccountResponse(u.getId(), u.getUsername(), u.getEmail(), u.getFullName(), u.getTenantId(),
            u.getRoles(), u.getPermissionGrants(),
            u.getLocationIds(), u.getMachineIds(), u.isActive(), u.isLocked(), u.isPendingApproval());
    }
}

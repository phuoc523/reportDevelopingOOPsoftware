package com.scentstation.identity.rbac;

import com.scentstation.identity.entity.Role;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** Used in controllers/services; direct REST calls must not choose their own tenant context. */
@Component("accessPolicy")
// TV1 [P1-04/P1-05] Lớp chính sách truy cập; phụ thuộc principal và ma trận quyền.
public class AccessPolicy {
    @Autowired(required = false)
    private ObservationRegistry observations = ObservationRegistry.NOOP;

    public AccountPrincipal current() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a == null || !(a.getPrincipal() instanceof AccountPrincipal actor) || !a.isAuthenticated()) {
            throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return actor;
    }

    public boolean has(String permissionName) {
        try { return has(Permission.valueOf(permissionName)); }
        catch (IllegalArgumentException ex) { return false; }
    }

    // Dependency: AccountPrincipal cung cấp vai trò/grant, RolePermissions quyết định quyền.
    public boolean has(Permission permission) {
        AccountPrincipal actor = current();
        return Observation.createNotStarted("identity.permission.check", observations)
            .observe(() -> RolePermissions.allowed(actor.roles(), actor.grants(), permission));
    }

    public boolean platform() { return current().roles().contains(Role.PLATFORM_SUPER_ADMIN); }

    // Cô lập tenant: đối chiếu ID yêu cầu với danh tính đã xác thực hoặc quyền platform.
    public boolean tenant(Long requestedTenantId) {
        return requestedTenantId != null && (platform()
            || requestedTenantId.equals(current().tenantId()));
    }

    /** Assigned operational scopes, if any, are an allowlist; never trust a client scope header. */
    // Kiểm tra tenant trước, sau đó phạm vi địa điểm/máy; technician-only phải được gán máy.
    public boolean scope(Long tenantId, Long locationId, Long machineId) {
        if (!tenant(tenantId)) return false;
        if (platform()) return true;
        AccountPrincipal a = current();
        boolean technicianOnly = a.roles().contains(Role.TECHNICIAN)
            && !a.roles().contains(Role.BRAND_ADMIN)
            && !a.roles().contains(Role.OPERATIONS_MANAGER);
        if (technicianOnly && (machineId == null || !a.machineIds().contains(machineId))) return false;
        if (locationId != null && !a.locationIds().isEmpty() && !a.locationIds().contains(locationId)) return false;
        if (machineId != null && !a.machineIds().isEmpty() && !a.machineIds().contains(machineId)) return false;
        return true;
    }
}

package com.scentstation.identity.security.rbac;

import com.scentstation.identity.entity.Role;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** Used in controllers/services; direct REST calls must not choose their own tenant context. */

// TV1 - Identity & Platform.
// P1-04: Kiểm tra phân quyền RBAC.
// P1-05: Kiểm tra Multi-Tenant và phạm vi truy cập.
//
// QUAN HỆ PHỤ THUỘC (Dependency):
// AccessPolicy -> AccountPrincipal.
// AccessPolicy -> RolePermissions.
// AccessPolicy -> SecurityContextHolder.

@Component("accessPolicy")
public class AccessPolicy {

    // Dependency Injection: Spring cung cấp ObservationRegistry.
    // Hỗ trợ theo dõi hoạt động kiểm tra quyền.
    @Autowired(required = false)
    private ObservationRegistry observations = ObservationRegistry.NOOP;

    // Lấy thông tin tài khoản đã được xác thực.
    // Không tin tưởng thông tin tài khoản do client tự khai báo.
    // Trả về HTTP 401 nếu chưa xác thực hợp lệ.
    public AccountPrincipal current() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a == null || !(a.getPrincipal() instanceof AccountPrincipal actor) || !a.isAuthenticated()) {
            throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return actor;
    }

    // OOP - Method Overloading (nạp chồng phương thức).
    // Kiểm tra quyền thông qua tên Permission.
    public boolean has(String permissionName) {
        try { return has(Permission.valueOf(permissionName)); }
        catch (IllegalArgumentException ex) { return false; }
    }

    // ==========================================
    // QUAN HỆ 1: USER - ROLE - PERMISSION
    // ==========================================
    // User có nhiều Role và quyền được cấp trực tiếp.
    // RolePermissions kiểm tra quyền hiệu lực.
    //
    // BẰNG CHỨNG:
    // actor.roles(): Tập vai trò của User.
    // actor.grants(): Tập quyền cấp trực tiếp.
    // RolePermissions.allowed(): Kiểm tra quyền yêu cầu.
    public boolean has(Permission permission) {
        AccountPrincipal actor = current();
        return Observation.createNotStarted("identity.permission.check", observations)
            .observe(() -> RolePermissions.allowed(actor.roles(), actor.grants(), permission));
    }

    // Kiểm tra vai trò quản trị toàn nền tảng.
    // BẰNG CHỨNG USER - ROLE:
    // Kiểm tra Role trong tập roles của tài khoản.
    public boolean platform() { return current().roles().contains(Role.PLATFORM_SUPER_ADMIN); }

    // ==========================================
    // QUAN HỆ 2: USER - TENANT (N-1)
    // ==========================================
    // Kiểm tra tài khoản có thuộc Tenant yêu cầu hay không.
    // Platform Super Admin được truy cập các Tenant.
    // Tài khoản khác phải có tenantId phù hợp.
    //
    // BẰNG CHỨNG:
    // requestedTenantId.equals(current().tenantId()).
    // Hỗ trợ cô lập dữ liệu giữa các thương hiệu.
    public boolean tenant(Long requestedTenantId) {
        return requestedTenantId != null && (platform()
            || requestedTenantId.equals(current().tenantId()));
    }

    /** Assigned operational scopes, if any, are an allowlist; never trust a client scope header. */

    // ==========================================
    // KIỂM TRA PHẠM VI TRUY CẬP
    // ==========================================
    // Kiểm tra lần lượt Tenant, Location và Machine.
    public boolean scope(Long tenantId, Long locationId, Long machineId) {

        // Từ chối nếu không có quyền truy cập Tenant.
        if (!tenant(tenantId)) return false;

        // Quản trị nền tảng được bỏ qua giới hạn phân công.
        if (platform()) return true;

        AccountPrincipal a = current();

        // Xác định tài khoản kỹ thuật viên không kiêm
        // vai trò quản trị thương hiệu hoặc quản lý vận hành.
        boolean technicianOnly = a.roles().contains(Role.TECHNICIAN)
            && !a.roles().contains(Role.BRAND_ADMIN)
            && !a.roles().contains(Role.OPERATIONS_MANAGER);

        // ==========================================
        // QUAN HỆ 3: USER - MACHINE (N-N)
        // ==========================================
        // Kỹ thuật viên thuộc nhóm technicianOnly
        // chỉ được truy cập máy đã được phân công.
        // BẰNG CHỨNG: a.machineIds().contains(machineId).
        if (technicianOnly && (machineId == null || !a.machineIds().contains(machineId))) return false;

        // ==========================================
        // QUAN HỆ 4: USER - LOCATION (N-N)
        // ==========================================
        // Nếu có locationId yêu cầu và tập phân công không rỗng,
        // địa điểm phải nằm trong phạm vi được cấp.
        // BẰNG CHỨNG: a.locationIds().contains(locationId).
        if (locationId != null && !a.locationIds().isEmpty() && !a.locationIds().contains(locationId)) return false;

        // Kiểm tra phạm vi máy nếu có machineId yêu cầu
        // và tập máy được phân công không rỗng.
        // BẰNG CHỨNG: a.machineIds().contains(machineId).
        if (machineId != null && !a.machineIds().isEmpty() && !a.machineIds().contains(machineId)) return false;

        // Cho phép khi vượt qua tất cả kiểm tra trên.
        return true;
    }
}

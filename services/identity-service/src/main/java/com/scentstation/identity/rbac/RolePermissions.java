package com.scentstation.identity.rbac;

import com.scentstation.identity.entity.Role;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** Default role grants. High-risk actions require an additional explicit grant. */
public final class RolePermissions {
    // TV1 [P1-04] Quan hệ Role <-> Permission N:N về nghiệp vụ, ánh xạ Map/Set trong Java.
    // Không có bảng role_permission hoặc @ManyToMany ở đây.
    private static final Map<Role, Set<Permission>> MATRIX = new EnumMap<>(Role.class);
    // Quyền nhạy cảm cần cấp tường minh (trừ quản trị nền tảng theo allowed()).
    private static final Set<Permission> HIGH_RISK = Set.of(
        Permission.REFUND_APPROVE, Permission.INVENTORY_ADJUST,
        Permission.DIAGNOSTIC_SPRAY, Permission.DEVICE_ACCESS_REVOKE);
    // Quyền chỉ dành cho quản trị nền tảng, kể cả khi có grant tường minh ở vai trò khác.
    private static final Set<Permission> PLATFORM_ONLY = Set.of(
        Permission.TENANT_MANAGE, Permission.PLATFORM_CONFIG_MANAGE,
        Permission.PLATFORM_ROLE_MANAGE, Permission.PLATFORM_AUDIT_READ,
        Permission.PLATFORM_REPORT_READ, Permission.DEVICE_ACCESS_REVOKE);

    static {
        MATRIX.put(Role.PLATFORM_SUPER_ADMIN, EnumSet.allOf(Permission.class));
        MATRIX.put(Role.BRAND_ADMIN, EnumSet.of(
            Permission.BRAND_PROFILE_READ, Permission.BRAND_PROFILE_EDIT,
            Permission.BRAND_USER_MANAGE, Permission.BRAND_ROLE_MANAGE,
            Permission.CATALOG_READ, Permission.CATALOG_MANAGE, Permission.CAMPAIGN_MANAGE,
            Permission.LOCATION_READ, Permission.LOCATION_MANAGE,
            Permission.MACHINE_READ, Permission.MACHINE_CONTROL, Permission.MACHINE_CONFIGURE,
            Permission.ORDER_READ, Permission.ORDER_REVIEW, Permission.REFUND_REQUEST,
            Permission.INVENTORY_READ, Permission.INVENTORY_MANAGE,
            Permission.MAINTENANCE_READ, Permission.MAINTENANCE_MANAGE,
            Permission.ALERT_READ, Permission.ALERT_MANAGE,
            Permission.REPORT_READ, Permission.REPORT_EXPORT,
            Permission.AUDIT_READ, Permission.NOTIFICATION_READ,
            Permission.NOTIFICATION_CONFIGURE));
        MATRIX.put(Role.OPERATIONS_MANAGER, EnumSet.of(
            Permission.BRAND_PROFILE_READ, Permission.LOCATION_READ,
            Permission.MACHINE_READ, Permission.MACHINE_CONTROL,
            Permission.ORDER_READ, Permission.ORDER_REVIEW, Permission.REFUND_REQUEST,
            Permission.INVENTORY_READ, Permission.MAINTENANCE_READ,
            Permission.MAINTENANCE_MANAGE, Permission.ALERT_READ,
            Permission.ALERT_MANAGE, Permission.REPORT_READ,
            Permission.NOTIFICATION_READ));
        MATRIX.put(Role.TECHNICIAN, EnumSet.of(
            Permission.MACHINE_READ, Permission.MAINTENANCE_READ,
            Permission.MAINTENANCE_MANAGE, Permission.ALERT_READ,
            Permission.INVENTORY_READ, Permission.NOTIFICATION_READ));
        MATRIX.put(Role.INVENTORY_STAFF, EnumSet.of(
            Permission.CATALOG_READ, Permission.MACHINE_READ,
            Permission.INVENTORY_READ, Permission.INVENTORY_MANAGE,
            Permission.ALERT_READ, Permission.NOTIFICATION_READ,
            Permission.REPORT_READ));
        MATRIX.put(Role.CUSTOMER, EnumSet.of(Permission.KIOSK_BROWSE, Permission.KIOSK_ORDER));
        MATRIX.put(Role.ADMIN, EnumSet.noneOf(Permission.class));
        MATRIX.put(Role.STAFF, EnumSet.noneOf(Permission.class));
    }

    private RolePermissions() {}

    public static Set<Role> effectiveRoles(Set<Role> assigned, Role legacy) {
        if (assigned != null && !assigned.isEmpty()) return Set.copyOf(assigned);
        return legacy == null ? Set.of() : Set.of(legacy);
    }

    // Kiểm tra quyền mặc định, quyền bổ sung và giới hạn quyền nhạy cảm.
    public static boolean allowed(Set<Role> roles, Set<Permission> explicitGrants, Permission requested) {
        if (roles.contains(Role.PLATFORM_SUPER_ADMIN)) return true;
        if (PLATFORM_ONLY.contains(requested)) return false;
        if (explicitGrants != null && explicitGrants.contains(requested)) return true;
        if (HIGH_RISK.contains(requested)) return false;
        return roles.stream().anyMatch(role -> MATRIX.getOrDefault(role, Set.of()).contains(requested));
    }

    // Hợp nhất quyền của nhiều vai trò, áp dụng chính sách quyền nhạy cảm/nền tảng.
    public static Set<Permission> effectivePermissions(Set<Role> roles, Set<Permission> explicitGrants) {
        if (roles.contains(Role.PLATFORM_SUPER_ADMIN)) {
            return Set.copyOf(MATRIX.get(Role.PLATFORM_SUPER_ADMIN));
        }
        EnumSet<Permission> effective = EnumSet.noneOf(Permission.class);
        for (Role role : roles) {
            effective.addAll(MATRIX.getOrDefault(role, Set.of()));
        }
        effective.removeAll(HIGH_RISK);
        if (explicitGrants != null) effective.addAll(explicitGrants);
        effective.removeAll(PLATFORM_ONLY);
        return Set.copyOf(effective);
    }

    public static boolean isHighRisk(Permission permission) { return HIGH_RISK.contains(permission); }
    public static boolean isPlatformOnly(Permission permission) { return PLATFORM_ONLY.contains(permission); }
    // Điều kiện cấp quyền của Brand Admin; không đồng nghĩa với toàn bộ quyền sử dụng trực tiếp.
    public static boolean mayBrandDelegate(Permission permission) {
        return !HIGH_RISK.contains(permission) && !PLATFORM_ONLY.contains(permission)
            && permission != Permission.BRAND_ROLE_MANAGE
            && permission != Permission.BRAND_USER_MANAGE;
    }
    public static Map<Role, Set<Permission>> matrix() {
        Map<Role, Set<Permission>> copy = new EnumMap<>(Role.class);
        MATRIX.forEach((role, permissions) -> copy.put(role, Set.copyOf(permissions)));
        return Map.copyOf(copy);
    }
}

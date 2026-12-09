package com.scentstation.identity.security.rbac;

import com.scentstation.identity.entity.Role;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** Default role grants. High-risk actions require an additional explicit grant. */

// TV1 - P1-04: Phân quyền RBAC đa vai trò.
// Quản lý quan hệ giữa Role và Permission.
// OOP: Đóng gói ma trận phân quyền bằng private static final.
public final class RolePermissions {

    // ==========================================
    // QUAN HỆ ROLE - PERMISSION (N-N)
    // ==========================================
    // Một Role có thể có nhiều Permission.
    // Một Permission có thể thuộc nhiều Role.
    //
    // BẰNG CHỨNG 1: Map<Role, Set<Permission>>.
    // BẰNG CHỨNG 2: MATRIX.put(Role, EnumSet).
    // BẰNG CHỨNG 3: MATRIX.getOrDefault kiểm tra quyền.
    //
    // Role và Permission là Enum, không phải Entity.
    // Quan hệ được triển khai bằng ma trận RBAC trong Java.
    // Không sử dụng @ManyToMany và không có bảng Role riêng.
    //
    // OOP: Map là interface, EnumMap là implementation.
    private static final Map<Role, Set<Permission>> MATRIX = new EnumMap<>(Role.class);

    // Các quyền có mức độ rủi ro cao.
    // Người dùng ngoài Platform Super Admin cần quyền cấp trực tiếp.
    private static final Set<Permission> HIGH_RISK = Set.of(
        Permission.REFUND_APPROVE, Permission.INVENTORY_ADJUST,
        Permission.DIAGNOSTIC_SPRAY, Permission.DEVICE_ACCESS_REVOKE);

    // Các quyền dành riêng cho quản trị nền tảng.
    private static final Set<Permission> PLATFORM_ONLY = Set.of(
        Permission.TENANT_MANAGE, Permission.PLATFORM_CONFIG_MANAGE,
        Permission.PLATFORM_ROLE_MANAGE, Permission.PLATFORM_AUDIT_READ,
        Permission.PLATFORM_REPORT_READ, Permission.DEVICE_ACCESS_REVOKE);

    // Khởi tạo ma trận Role - Permission.
    static {

        // Quản trị nền tảng: Có toàn bộ quyền.
        EnumSet<Permission> platformPermissions = EnumSet.allOf(Permission.class);
        platformPermissions.remove(Permission.MACHINE_MAINTENANCE_CONTROL);
        MATRIX.put(Role.PLATFORM_SUPER_ADMIN, platformPermissions);

        // Quản trị thương hiệu: Quản lý nhân viên, sản phẩm,
        // máy, đơn hàng, kho, báo cáo và thông báo.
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

        // Quản lý vận hành: Điều phối hoạt động,
        // theo dõi máy, đơn hàng, kho và bảo trì.
        MATRIX.put(Role.OPERATIONS_MANAGER, EnumSet.of(
            Permission.BRAND_PROFILE_READ, Permission.LOCATION_READ,
            Permission.MACHINE_READ, Permission.MACHINE_CONTROL, Permission.MACHINE_MAINTENANCE_CONTROL,
            Permission.ORDER_READ, Permission.ORDER_REVIEW, Permission.REFUND_REQUEST,
            Permission.INVENTORY_READ, Permission.MAINTENANCE_READ,
            Permission.MAINTENANCE_MANAGE, Permission.ALERT_READ,
            Permission.ALERT_MANAGE, Permission.REPORT_READ,
            Permission.NOTIFICATION_READ));

        // Kỹ thuật viên: Theo dõi máy, bảo trì và cảnh báo.
        // Phạm vi máy được kiểm tra tại AccessPolicy.
        MATRIX.put(Role.TECHNICIAN, EnumSet.of(
            Permission.MACHINE_READ, Permission.MACHINE_MAINTENANCE_CONTROL, Permission.MAINTENANCE_READ,
            Permission.MAINTENANCE_MANAGE, Permission.ALERT_READ,
            Permission.INVENTORY_READ, Permission.NOTIFICATION_READ));

        // Nhân viên kho: Theo dõi và quản lý tồn kho.
        MATRIX.put(Role.INVENTORY_STAFF, EnumSet.of(
            Permission.CATALOG_READ, Permission.MACHINE_READ,
            Permission.INVENTORY_READ, Permission.INVENTORY_MANAGE,
            Permission.ALERT_READ, Permission.NOTIFICATION_READ,
            Permission.REPORT_READ));

        // Khách hàng: Xem sản phẩm và đặt hàng tại kiosk.
        MATRIX.put(Role.CUSTOMER, EnumSet.of(Permission.KIOSK_BROWSE, Permission.KIOSK_ORDER));

        // ADMIN và STAFF chỉ còn trong dữ liệu cũ. Chúng không có mục trong ma trận quyền.
    }

    // Không cho phép khởi tạo đối tượng RolePermissions.
    private RolePermissions() {}

    // User lấy vai trò từ user_roles. Migration chỉ bổ sung role hợp lệ
    // từ cột cũ khi tài khoản chưa có bất kỳ bản ghi vai trò nào.
    // ==========================================
    // KIỂM TRA QUAN HỆ ROLE - PERMISSION
    // ==========================================
    // Xác định người dùng có quyền thực hiện hành động hay không.
    // Thứ tự kiểm tra:
    // 1. Quyền quản trị toàn nền tảng.
    // 2. Quyền dành riêng cho nền tảng.
    // 3. Quyền được cấp trực tiếp.
    // 4. Quyền có mức rủi ro cao.
    // 5. Quyền mặc định từ các Role.
    public static boolean allowed(Set<Role> roles, Set<Permission> explicitGrants, Permission requested) {
        if (requested == Permission.MACHINE_MAINTENANCE_CONTROL) {
            return !roles.contains(Role.PLATFORM_SUPER_ADMIN)
                && (roles.contains(Role.OPERATIONS_MANAGER) || roles.contains(Role.TECHNICIAN));
        }
        if (roles.contains(Role.PLATFORM_SUPER_ADMIN)) return true;
        if (PLATFORM_ONLY.contains(requested)) return false;
        if (explicitGrants != null && explicitGrants.contains(requested)) return true;
        if (HIGH_RISK.contains(requested)) return false;
        return roles.stream().anyMatch(role -> MATRIX.getOrDefault(role, Set.of()).contains(requested));
    }

    // ==========================================
    // QUAN HỆ USER - ROLE - PERMISSION
    // ==========================================
    // Tổng hợp quyền hiệu lực từ nhiều Role.
    // Loại bỏ quyền rủi ro cao mặc định.
    // Bổ sung quyền được cấp trực tiếp.
    // Loại bỏ quyền dành riêng cho nền tảng.
    public static Set<Permission> effectivePermissions(Set<Role> roles, Set<Permission> explicitGrants) {
        if (roles.contains(Role.PLATFORM_SUPER_ADMIN)) {
            return Set.copyOf(MATRIX.get(Role.PLATFORM_SUPER_ADMIN));
        }
        EnumSet<Permission> effective = EnumSet.noneOf(Permission.class);
        for (Role role : roles) {
            effective.addAll(MATRIX.getOrDefault(role, Set.of()));
        }
        effective.removeAll(HIGH_RISK);
        if (explicitGrants != null) {
            explicitGrants.stream()
                .filter(permission -> permission != Permission.MACHINE_MAINTENANCE_CONTROL)
                .forEach(effective::add);
        }
        effective.removeAll(PLATFORM_ONLY);
        return Set.copyOf(effective);
    }

    // Kiểm tra quyền có mức độ rủi ro cao.
    public static boolean isHighRisk(Permission permission) { return HIGH_RISK.contains(permission); }

    // Kiểm tra quyền dành riêng cho nền tảng.
    public static boolean isPlatformOnly(Permission permission) { return PLATFORM_ONLY.contains(permission); }

    // Kiểm tra quyền mà quản trị thương hiệu được phép cấp lại.
    // Không được cấp lại quyền rủi ro cao,
    // quyền nền tảng hoặc quyền quản lý Role và User.
    public static boolean mayBrandDelegate(Permission permission) {
        return !HIGH_RISK.contains(permission) && !PLATFORM_ONLY.contains(permission)
            && permission != Permission.MACHINE_MAINTENANCE_CONTROL
            && permission != Permission.BRAND_ROLE_MANAGE
            && permission != Permission.BRAND_USER_MANAGE;
    }

    // OOP - Encapsulation:
    // Trả về bản sao không thể chỉnh sửa của ma trận RBAC.
    // Bảo vệ dữ liệu phân quyền gốc.
    public static Map<Role, Set<Permission>> matrix() {
        Map<Role, Set<Permission>> copy = new EnumMap<>(Role.class);
        MATRIX.forEach((role, permissions) -> copy.put(role, Set.copyOf(permissions)));
        return Map.copyOf(copy);
    }
}

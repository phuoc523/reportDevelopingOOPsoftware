package com.scentstation.identity.entity;

/** Business roles accepted by the authorization model. */

// TV1 - P1-04: Phân quyền RBAC đa vai trò.
// Role là Enum định nghĩa các vai trò trong hệ thống.
//
// QUAN HỆ USER - ROLE (N-N về nghiệp vụ):
// Bằng chứng: Set<Role> roles trong User.java.
// Một User có nhiều Role, một Role được gán cho nhiều User.
//
// QUAN HỆ ROLE - PERMISSION (N-N về nghiệp vụ):
// Bằng chứng: Map<Role, Set<Permission>> MATRIX
// trong RolePermissions.java.
//
// Role không phải Entity nên không dùng @ManyToMany.

public enum Role {

    // Quản trị viên toàn bộ nền tảng.
    PLATFORM_SUPER_ADMIN,

    // Quản trị viên từng thương hiệu.
    BRAND_ADMIN,

    // Quản lý hoạt động vận hành.
    OPERATIONS_MANAGER,

    // Kỹ thuật viên bảo trì máy được phân công.
    TECHNICIAN,

    // Nhân viên quản lý kho nước hoa.
    INVENTORY_STAFF,

    // Khách hàng sử dụng kiosk.
    CUSTOMER;


    // ADMIN và STAFF là giá trị lịch sử, không tham gia enum nghiệp vụ hoặc ma trận RBAC.
    // Tài khoản nhân viên chưa có vai trò hoặc chờ duyệt dùng AccountStatus.
}

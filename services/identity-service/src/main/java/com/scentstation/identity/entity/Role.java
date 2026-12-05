package com.scentstation.identity.entity;

/** Persisted role names. Legacy values stay readable for existing accounts. */
// TV1 [P1-04] Enum vai trò lưu dưới dạng tên; không phải Entity hay lớp cha của User.
public enum Role {
    // Quản trị toàn nền tảng; quyền hiệu lực do RolePermissions quyết định.
    PLATFORM_SUPER_ADMIN,
    // Quản trị thương hiệu; giới hạn tenant được kiểm tra ở AccessPolicy.
    BRAND_ADMIN,
    // Quản lý vận hành trong phạm vi được cấp.
    OPERATIONS_MANAGER,
    // Kỹ thuật viên: phạm vi máy được phân công là điều kiện bổ sung.
    TECHNICIAN,
    // Nhân viên kho: quyền mặc định theo ma trận RBAC.
    INVENTORY_STAFF,
    // Khách hàng: quyền kiosk theo ma trận, không mặc định có quyền quản trị.
    CUSTOMER,
    /** Legacy roles: not granted brand/platform privileges by default. */
    // ADMIN/STAFF là giá trị tương thích cũ; không có quyền mặc định trong MATRIX.
    // Đề phân công P1-04 nhắc Viewer, nhưng enum hiện chưa có VIEWER; không tự suy ra đã hỗ trợ.

    // Role hỗ trợ tương thích
    ADMIN,
        // Tương thích ngược với tài khoản Admin cũ.
    // Không có quyền mặc định trong RBAC.
    STAFF
     // Tương thích ngược với tài khoản nhân viên cũ.
    // Sử dụng cho nhân viên đang chờ phê duyệt.
    // Không có quyền mặc định trong RBAC.
}

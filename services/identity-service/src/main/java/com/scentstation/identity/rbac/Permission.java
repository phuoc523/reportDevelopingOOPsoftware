package com.scentstation.identity.rbac;

/** Fine-grained capability identifiers shared in the authorization contract. */
// TV1 [P1-04/P1-08] Danh mục quyền thao tác chung; Enum không phải bảng Entity.
public enum Permission {
    // Quyền cấp nền tảng.
    TENANT_MANAGE, PLATFORM_CONFIG_MANAGE, PLATFORM_ROLE_MANAGE,
    PLATFORM_AUDIT_READ, PLATFORM_REPORT_READ, DEVICE_ACCESS_REVOKE,
    // Quyền quản trị thương hiệu và nhân sự.
    BRAND_PROFILE_READ, BRAND_PROFILE_EDIT, BRAND_USER_MANAGE, BRAND_ROLE_MANAGE,
    // Quyền nghiệp vụ danh mục, máy, đơn, kho và bảo trì; service sở hữu thực thi nghiệp vụ.
    CATALOG_READ, CATALOG_MANAGE, CAMPAIGN_MANAGE,
    LOCATION_READ, LOCATION_MANAGE,
    MACHINE_READ, MACHINE_CONTROL, MACHINE_CONFIGURE,
    ORDER_READ, ORDER_REVIEW, REFUND_REQUEST, REFUND_APPROVE,
    INVENTORY_READ, INVENTORY_MANAGE, INVENTORY_ADJUST,
    MAINTENANCE_READ, MAINTENANCE_MANAGE, DIAGNOSTIC_SPRAY,
    // Quyền cảnh báo, báo cáo, audit, thông báo và kiosk.
    ALERT_READ, ALERT_MANAGE,
    REPORT_READ, REPORT_EXPORT, AUDIT_READ,
    NOTIFICATION_READ, NOTIFICATION_CONFIGURE,
    KIOSK_BROWSE, KIOSK_ORDER
}

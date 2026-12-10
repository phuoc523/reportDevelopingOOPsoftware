package com.scentstation.identity.entity;

import jakarta.persistence.*;

// TV1 - Identity & Platform.
// P1-01/P1-05: Quản lý thương hiệu và Multi-Tenant.
//
// QUAN HỆ 1: TENANT - USER (1-N).
// Một Tenant có thể có nhiều User.
// BẰNG CHỨNG: @ManyToOne trong User.java,
// sử dụng cột tenant_id tham chiếu Tenant.id.
// Không cần khai báo thêm @OneToMany.
//
// QUAN HỆ 2: TENANT - AUDIT EVENT (1-N).
// Một Tenant có thể có nhiều bản ghi nhật ký.
// BẰNG CHỨNG: tenantId trong AuditEvent.java.
// Đây là quan hệ tham chiếu logic.

@Entity
@Table(name = "brand_tenants", uniqueConstraints = @UniqueConstraint(columnNames = "code"))
public class Tenant {

    // Trạng thái hoạt động của thương hiệu.
    public enum Status { ACTIVE, SUSPENDED }

    // Khóa chính của Tenant.
    // Được tham chiếu bởi User và AuditEvent.
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // Mã thương hiệu duy nhất.
    @Column(nullable = false, length = 64, unique = true)
    private String code;

    // Tên thương hiệu.
    @Column(nullable = false, length = 160)
    private String name;

    // Đường dẫn logo thương hiệu.
    @Column(length = 1024)
    private String logoUrl;

    // Mô tả thương hiệu.
    @Column(length = 2000)
    private String description;

    // Email liên hệ.
    @Column(length = 160)
    private String contactEmail;

    // Số điện thoại liên hệ.
    @Column(length = 40)
    private String contactPhone;

    // Nội dung hiển thị trên kiosk.
    @Column(length = 3000)
    private String kioskContent;

    // QUAN HỆ TENANT - STATUS:
    // Mỗi Tenant có một trạng thái.
    // Status là Enum, không phải Entity.
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20)
    private Status status = Status.ACTIVE;

    // Constructor không tham số phục vụ JPA.
    protected Tenant() {}

    // Khởi tạo đối tượng Tenant.
    public Tenant(String code, String name) { this.code = code; this.name = name; }

    // OOP - Encapsulation: Truy xuất thuộc tính private.
    public Long getId() { return id; }
    public String getCode() { return code; }
    public String getName() { return name; }
    public String getLogoUrl() { return logoUrl; }
    public String getDescription() { return description; }
    public String getContactEmail() { return contactEmail; }
    public String getContactPhone() { return contactPhone; }
    public String getKioskContent() { return kioskContent; }
    public Status getStatus() { return status; }

    // OOP - Encapsulation: Cập nhật thuộc tính.
    public void setName(String name) { this.name = name; }
    public void setLogoUrl(String logoUrl) { this.logoUrl = logoUrl; }
    public void setDescription(String description) { this.description = description; }
    public void setContactEmail(String contactEmail) { this.contactEmail = contactEmail; }
    public void setContactPhone(String contactPhone) { this.contactPhone = contactPhone; }
    public void setKioskContent(String kioskContent) { this.kioskContent = kioskContent; }
    public void setStatus(Status status) { this.status = status; }
}

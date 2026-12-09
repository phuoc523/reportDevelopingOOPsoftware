package com.scentstation.identity.entity;

import jakarta.persistence.*;
import java.time.Instant;

// TV1 - Identity & Platform.
// Entity quản lý nhật ký hoạt động và truy vết hệ thống.
// OOP: Đóng gói dữ liệu bằng các thuộc tính private.
@Entity
@Table(name = "identity_audit_events", indexes = {
    @Index(name = "idx_identity_audit_tenant_time", columnList = "tenant_id,occurred_at")
})
public class AuditEvent {

    // Khóa chính của bảng identity_audit_events.
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // Thời điểm xảy ra hoạt động.
    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt = Instant.now();

    // ==========================================
    // QUAN HỆ 1: AUDIT EVENT - USER (N-1)
    // ==========================================
    // Một User có thể thực hiện nhiều hoạt động.
    // Một AuditEvent tham chiếu tối đa một User.
    // BẰNG CHỨNG: actorId tham chiếu đến User.id.
    // Có thể null nếu chưa xác định được tài khoản.
    // Lưu ID để bảo toàn lịch sử nhật ký.
    // Không khai báo khóa ngoại JPA trực tiếp.
    private Long actorId;

    // ==========================================
    // QUAN HỆ 2: AUDIT EVENT - TENANT (N-1)
    // ==========================================
    // Một Tenant có thể có nhiều bản ghi nhật ký.
    // Một AuditEvent thuộc tối đa một Tenant.
    // BẰNG CHỨNG: tenantId tham chiếu Tenant.id.
    // Cột tenant_id lưu phạm vi thương hiệu.
    // Không khai báo khóa ngoại JPA trực tiếp.
    @Column(name = "tenant_id")
    private Long tenantId;

    // Hành động được thực hiện.
    @Column(nullable = false, length = 80)
    private String action;

    // ==========================================
    // QUAN HỆ 3: AUDIT EVENT - TARGET
    // ==========================================
    // Tham chiếu logic đến đối tượng bị tác động.
    // targetType: Loại đối tượng.
    // targetId: ID của đối tượng.
    // Có thể ghi nhận nhiều loại đối tượng khác nhau.
    // Không phải quan hệ Entity JPA trực tiếp.
    @Column(nullable = false, length = 80)
    private String targetType;

    @Column(length = 160)
    private String targetId;

    // Kết quả của hành động.
    @Column(nullable = false, length = 20)
    private String outcome;

    // Trạng thái dữ liệu trước khi thay đổi.
    @Column(length = 1000)
    private String beforeState;

    // Trạng thái dữ liệu sau khi thay đổi.
    @Column(length = 1000)
    private String afterState;

    // Constructor không tham số phục vụ JPA.
    protected AuditEvent() {}

    // Khởi tạo nhật ký cùng các thông tin tham chiếu.
    public AuditEvent(Long actorId, Long tenantId, String action, String targetType, String targetId,
                      String outcome, String beforeState, String afterState) {
        this.actorId = actorId;
        this.tenantId = tenantId;
        this.action = action;
        this.targetType = targetType;
        this.targetId = targetId;
        this.outcome = outcome;
        this.beforeState = beforeState;
        this.afterState = afterState;
    }

    // OOP - Encapsulation: Getter truy xuất dữ liệu.
    public Long getId() { return id; }
    public Instant getOccurredAt() { return occurredAt; }
    public Long getActorId() { return actorId; }
    public Long getTenantId() { return tenantId; }
    public String getAction() { return action; }
    public String getTargetType() { return targetType; }
    public String getTargetId() { return targetId; }
    public String getOutcome() { return outcome; }
    public String getBeforeState() { return beforeState; }
    public String getAfterState() { return afterState; }
}

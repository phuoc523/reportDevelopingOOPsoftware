package com.scentstation.identity.entity;

import com.scentstation.identity.security.rbac.Permission;
import jakarta.persistence.*;
import java.util.HashSet;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.Set;
import org.hibernate.annotations.BatchSize;

// TV1 - Identity & Platform.
// Entity tài khoản, quản lý vai trò, quyền hạn và phạm vi truy cập.
// OOP: Đóng gói dữ liệu thông qua thuộc tính private.
@Entity
@Table(name = "users")
public class User {
    private static final String LEGACY_ROLE_COLUMN = "enum('ADMIN','BRAND_ADMIN','CUSTOMER',"
        + "'INVENTORY_STAFF','OPERATIONS_MANAGER','PLATFORM_SUPER_ADMIN','STAFF','TECHNICIAN')";

    // Khóa chính của bảng users.
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 80)
    private String username;

    @Column(nullable = false, unique = true, length = 160)
    private String email;

    @Column(nullable = false)
    private String password;

    @Column(nullable = false, length = 120)
    private String fullName;

    @Column(nullable = false)
    private boolean active = true;

    // Cột tương thích schema cũ. Quyền nghiệp vụ chỉ đọc từ user_roles.
    @Column(name = "role", nullable = false, length = 40, columnDefinition = LEGACY_ROLE_COLUMN)
    private String legacyRole = "STAFF";

    @Column(nullable = false)
    private boolean locked = false;

    // P1-02: Trạng thái tài khoản chờ phê duyệt.
    @Column(name = "pending_approval", nullable = false, columnDefinition = "bit(1) default 0")
    private boolean pendingApproval = false;

    // ==========================================
    // QUAN HỆ 1: USER - TENANT (N-1)
    // ==========================================
    // Giữ nguyên tenantId để tương thích logic cũ.
    @Column(name = "tenant_id")
    private Long tenantId;

    // BẰNG CHỨNG QUAN HỆ: @ManyToOne.
    // Nhiều User có thể thuộc cùng một Tenant.
    // Một User thuộc tối đa một Tenant (0..1).
    // Sử dụng lại cột tenant_id hiện có.
    // Mapping chỉ đọc, không ghi đè tenantId.
    // NO_CONSTRAINT: Không yêu cầu Hibernate tạo thêm FK.
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(
        name = "tenant_id",
        insertable = false,
        updatable = false,
        foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT)
    )
    private Tenant tenant;

    // P1-03: Phiên bản token hỗ trợ thu hồi JWT cũ.
    @Column(nullable = false)
    private long tokenVersion = 0;

    // ==========================================
    // QUAN HỆ 2: USER - ROLE (N-N VỀ NGHIỆP VỤ)
    // ==========================================
    // Một User có thể có nhiều Role.
    // Một Role có thể được gán cho nhiều User.
    // Role là Enum nên sử dụng @ElementCollection.
    // BẰNG CHỨNG: Set<Role>, user_roles, user_id.
    // Quan hệ bảng: users (1) - (N) user_roles.
    @ElementCollection(fetch = FetchType.EAGER)
    @BatchSize(size = 32)
    @CollectionTable(name = "user_roles", joinColumns = @JoinColumn(name = "user_id"),
        uniqueConstraints = @UniqueConstraint(columnNames = {"user_id", "role_name"}))
    @Column(name = "role_name", nullable = false, length = 48, columnDefinition = LEGACY_ROLE_COLUMN)
    // Mapping chuỗi giữ dữ liệu ADMIN/STAFF cũ. getRoles() chỉ trả về sáu giá trị hợp lệ.
    private Set<String> roles = new HashSet<>();

    // ==========================================
    // QUAN HỆ 3: USER - PERMISSION (N-N)
    // ==========================================
    // Một User có thể được cấp nhiều Permission.
    // Một Permission có thể được cấp cho nhiều User.
    // BẰNG CHỨNG: Set<Permission> và user_id.
    // Quan hệ bảng:
    // users (1) - (N) user_permission_grants.
    @ElementCollection(fetch = FetchType.EAGER)
    @BatchSize(size = 32)
    @CollectionTable(name = "user_permission_grants", joinColumns = @JoinColumn(name = "user_id"),
        uniqueConstraints = @UniqueConstraint(columnNames = {"user_id", "permission_name"}))
    @Enumerated(EnumType.STRING) @Column(name = "permission_name", nullable = false, length = 64)
    private Set<Permission> permissionGrants = new HashSet<>();

    // ==========================================
    // QUAN HỆ 4: USER - LOCATION (N-N)
    // ==========================================
    // Một User có thể được phân công nhiều địa điểm.
    // Một địa điểm có thể được phân công nhiều User.
    // BẰNG CHỨNG: locationIds, user_id, location_id.
    // Quan hệ bảng:
    // users (1) - (N) user_location_scopes.
    // Tham chiếu bằng ID giữa các Microservice.
    @ElementCollection(fetch = FetchType.EAGER)
    @BatchSize(size = 32)
    @CollectionTable(name = "user_location_scopes", joinColumns = @JoinColumn(name = "user_id"))
    @Column(name = "location_id", nullable = false)
    private Set<Long> locationIds = new HashSet<>();

    // ==========================================
    // QUAN HỆ 5: USER - MACHINE (N-N)
    // ==========================================
    // Một User có thể được phân công nhiều máy.
    // Một máy có thể được phân công nhiều User.
    // BẰNG CHỨNG: machineIds, user_id, machine_id.
    // Quan hệ bảng:
    // users (1) - (N) user_machine_scopes.
    // AccessPolicy kiểm tra phạm vi máy được cấp.
    @ElementCollection(fetch = FetchType.EAGER)
    @BatchSize(size = 32)
    @CollectionTable(name = "user_machine_scopes", joinColumns = @JoinColumn(name = "user_id"))
    @Column(name = "machine_id", nullable = false)
    private Set<Long> machineIds = new HashSet<>();

    // Constructor không tham số phục vụ JPA.
    protected User() {}

    // Khởi tạo tài khoản và vai trò ban đầu.
    public User(String username, String email, String password, String fullName, Role role) {
        this.username = username;
        this.email = email;
        this.password = password;
        this.fullName = fullName;
        if (role != null) {
            this.roles.add(role.name());
            this.legacyRole = role.name();
        }
    }

    // GETTER - Đóng gói dữ liệu.
    public Long getId() { return id; }
    public String getUsername() { return username; }
    public String getEmail() { return email; }
    public String getPassword() { return password; }
    public String getFullName() { return fullName; }
    public Set<Role> effectiveRoles() {
        return pendingApproval || locked || !active ? Set.of() : getRoles();
    }

    public String compatibilityRole() {
        return effectiveRoles().stream().sorted().findFirst().map(Role::name).orElse("STAFF");
    }

    public AccountStatus status() {
        return AccountStatus.from(active, locked, pendingApproval, getRoles().isEmpty());
    }
    public boolean isActive() { return active; }
    public boolean isLocked() { return locked; }
    public boolean isPendingApproval() { return pendingApproval; }
    public Long getTenantId() { return tenantId; }
    public long getTokenVersion() { return tokenVersion; }
    public Set<Role> getRoles() {
        return java.util.Arrays.stream(Role.values())
            .filter(role -> roles.contains(role.name()))
            .collect(Collectors.toUnmodifiableSet());
    }
    public Set<Permission> getPermissionGrants() { return Set.copyOf(permissionGrants); }
    public Set<Long> getLocationIds() { return Set.copyOf(locationIds); }
    public Set<Long> getMachineIds() { return Set.copyOf(machineIds); }

    // SETTER - Cập nhật dữ liệu.
    public void setTenantId(Long tenantId) {
        if (!Objects.equals(this.tenantId, tenantId)) {
            this.tenantId = tenantId;
            revokeSessions();
        }
    }
    public void setActive(boolean active) { this.active = active; revokeSessions(); }
    public void setLocked(boolean locked) { this.locked = locked; revokeSessions(); }

    public void setPendingApproval(boolean pendingApproval) {
        if (this.pendingApproval != pendingApproval) {
            this.pendingApproval = pendingApproval;
            revokeSessions();
        }
    }

    public void setPassword(String hash) { this.password = hash; revokeSessions(); }
    public void setUsername(String username) { this.username = username; revokeSessions(); }
    public void setEmail(String email) { this.email = email; }
    public void setFullName(String fullName) { this.fullName = fullName; }

    // Cập nhật quan hệ User - Role.
    // OOP: Sử dụng interface Set và implementation HashSet.
    public void setRoles(Set<Role> roles) {
        this.roles = Set.copyOf(roles).stream().map(Role::name)
            .collect(Collectors.toCollection(HashSet::new));
        this.legacyRole = roles.stream().sorted().findFirst().map(Role::name).orElse("STAFF");
        revokeSessions();
    }

    // Cập nhật quan hệ User - Permission.
    public void setPermissionGrants(Set<Permission> grants) {
        this.permissionGrants = new HashSet<>(grants);
        revokeSessions();
    }

    // Cập nhật quan hệ User - Location.
    public void setLocationIds(Set<Long> ids) { this.locationIds = new HashSet<>(ids); revokeSessions(); }

    // Cập nhật quan hệ User - Machine.
    public void setMachineIds(Set<Long> ids) { this.machineIds = new HashSet<>(ids); revokeSessions(); }

    // P1-03: Thu hồi phiên đăng nhập thông qua tokenVersion.
    public void revokeSessions() { tokenVersion++; }
}

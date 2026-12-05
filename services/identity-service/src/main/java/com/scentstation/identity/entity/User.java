package com.scentstation.identity.entity;

import com.scentstation.identity.rbac.Permission;
import jakarta.persistence.*;
import java.util.HashSet;
import java.util.Set;
import org.hibernate.annotations.BatchSize;

// TV1 [P1-02/P1-04/P1-05] Entity tài khoản: đóng gói trạng thái và phạm vi quyền.
@Entity
@Table(name = "users")
public class User {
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
    /** Retained for compatibility with existing records and old API consumers. */
    // User -> Role: một giá trị vai trò tương thích cũ, không phải liên kết Entity JPA.
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 40)
    private Role role;
    @Column(nullable = false)
    private boolean active = true;
    @Column(nullable = false)
    private boolean locked = false;
    // P1-02: trạng thái chờ duyệt; AccountPrincipal giới hạn quyền trong thời gian này.
    @Column(name = "pending_approval", nullable = false, columnDefinition = "bit(1) default 0")
    private boolean pendingApproval = false;
    // P1-05: User -> Tenant (N:0..1 về nghiệp vụ), lưu ID, không dùng @ManyToOne.
    @Column(name = "tenant_id")
    private Long tenantId;
    @Column(nullable = false)
    // P1-03: phiên bản phiên dùng để vô hiệu hóa JWT cũ khi trạng thái/quyền thay đổi.
    private long tokenVersion = 0;

    // User -> Role: tập Enum nhiều giá trị, users 1:N user_roles; không phải @ManyToMany Entity.
    @ElementCollection(fetch = FetchType.EAGER)
    @BatchSize(size = 32)
    @CollectionTable(name = "user_roles", joinColumns = @JoinColumn(name = "user_id"),
        uniqueConstraints = @UniqueConstraint(columnNames = {"user_id", "role_name"}))
    @Enumerated(EnumType.STRING) @Column(name = "role_name", nullable = false, length = 48)
    private Set<Role> roles = new HashSet<>();

    // User -> Permission: tập quyền cấp trực tiếp; users 1:N user_permission_grants.
    @ElementCollection(fetch = FetchType.EAGER)
    @BatchSize(size = 32)
    @CollectionTable(name = "user_permission_grants", joinColumns = @JoinColumn(name = "user_id"),
        uniqueConstraints = @UniqueConstraint(columnNames = {"user_id", "permission_name"}))
    @Enumerated(EnumType.STRING) @Column(name = "permission_name", nullable = false, length = 64)
    private Set<Permission> permissionGrants = new HashSet<>();

    // User -> Location: tập ID phân công, không ánh xạ Entity của Machine Service.
    @ElementCollection(fetch = FetchType.EAGER)
    @BatchSize(size = 32)
    @CollectionTable(name = "user_location_scopes", joinColumns = @JoinColumn(name = "user_id"))
    @Column(name = "location_id", nullable = false)
    private Set<Long> locationIds = new HashSet<>();

    // User -> Machine: tập ID phân công; AccessPolicy kiểm tra phạm vi thực tế.
    @ElementCollection(fetch = FetchType.EAGER)
    @BatchSize(size = 32)
    @CollectionTable(name = "user_machine_scopes", joinColumns = @JoinColumn(name = "user_id"))
    @Column(name = "machine_id", nullable = false)
    private Set<Long> machineIds = new HashSet<>();

    protected User() {}

    public User(String username, String email, String password, String fullName, Role role) {
        this.username = username;
        this.email = email;
        this.password = password;
        this.fullName = fullName;
        this.role = role;
        this.roles.add(role);
    }

    public Long getId() { return id; }
    public String getUsername() { return username; }
    public String getEmail() { return email; }
    public String getPassword() { return password; }
    public String getFullName() { return fullName; }
    public Role getRole() { return role; }
    public boolean isActive() { return active; }
    public boolean isLocked() { return locked; }
    public boolean isPendingApproval() { return pendingApproval; }
    public Long getTenantId() { return tenantId; }
    public long getTokenVersion() { return tokenVersion; }
    public Set<Role> getRoles() { return roles == null ? Set.of() : roles; }
    public Set<Permission> getPermissionGrants() { return permissionGrants == null ? Set.of() : permissionGrants; }
    public Set<Long> getLocationIds() { return locationIds == null ? Set.of() : locationIds; }
    public Set<Long> getMachineIds() { return machineIds == null ? Set.of() : machineIds; }

    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }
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
    // Đóng gói: kiểm tra tập vai trò, đồng bộ role cũ và thu hồi phiên.
    public void setRoles(Set<Role> roles) {
        if (roles == null || roles.isEmpty()) throw new IllegalArgumentException("At least one role is required");
        this.roles = new HashSet<>(roles);
        this.role = roles.stream().sorted().findFirst().orElseThrow();
        revokeSessions();
    }
    public void setPermissionGrants(Set<Permission> grants) {
        this.permissionGrants = new HashSet<>(grants);
        revokeSessions();
    }
    public void setLocationIds(Set<Long> ids) { this.locationIds = new HashSet<>(ids); revokeSessions(); }
    public void setMachineIds(Set<Long> ids) { this.machineIds = new HashSet<>(ids); revokeSessions(); }
    // P1-03: tăng tokenVersion; việc từ chối JWT cũ thực hiện ở lớp xác thực.
    public void revokeSessions() { tokenVersion++; }
}

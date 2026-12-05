package com.scentstation.identity.entity;

import com.scentstation.identity.rbac.Permission;
import jakarta.persistence.*;
import java.util.HashSet;
import java.util.Set;
import org.hibernate.annotations.BatchSize;

// TV1 - IDENTITY & PLATFORM
// P1-02: Quản lý tài khoản.
// P1-03: Xác thực và quản lý phiên đăng nhập.
// P1-04: Phân quyền RBAC đa vai trò.
// P1-05: Cô lập dữ liệu Multi-Tenant và phạm vi vận hành.

// Entity User đại diện cho tài khoản người dùng.
// OOP - Encapsulation: Đóng gói dữ liệu bằng thuộc tính private,
// truy cập và cập nhật thông qua getter, setter.
@Entity
@Table(name = "users")
public class User {

    // Khóa chính, định danh duy nhất của tài khoản.
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // Tên đăng nhập không được null và không được trùng.
    @Column(nullable = false, unique = true, length = 80)
    private String username;

    // Email không được null và không được trùng.
    @Column(nullable = false, unique = true, length = 160)
    private String email;

    // Lưu giá trị mật khẩu đã được xử lý ở tầng Service.
    @Column(nullable = false)
    private String password;

    // Họ và tên của người dùng.
    @Column(nullable = false, length = 120)
    private String fullName;

    /** Retained for compatibility with existing records and old API consumers. */

    // QUAN HỆ USER - ROLE (vai trò tương thích cũ).
    // Một User lưu một giá trị Role để tương thích ngược.
    // Role là Enum, không phải Entity độc lập.
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 40)
    private Role role;

    // P1-02: Trạng thái kích hoạt tài khoản.
    @Column(nullable = false)
    private boolean active = true;

    // P1-02: Trạng thái khóa tài khoản.
    @Column(nullable = false)
    private boolean locked = false;

    // P1-02: Trạng thái tài khoản đang chờ phê duyệt.
    // AccountPrincipal giới hạn quyền của tài khoản chờ duyệt.
    @Column(name = "pending_approval", nullable = false, columnDefinition = "bit(1) default 0")
    private boolean pendingApproval = false;

    // ==================================================
    // QUAN HỆ 1: USER - TENANT (N-1)
    // ==================================================
    // Một Tenant có thể có nhiều User.
    // Một User thuộc tối đa một Tenant (0..1).
    // Liên kết bằng tenantId, không ánh xạ @ManyToOne.
    // P1-05: Hỗ trợ cô lập dữ liệu giữa các thương hiệu.
    @Column(name = "tenant_id")
    private Long tenantId;

    // P1-03: Phiên bản token dùng để thu hồi JWT cũ.
    // Khi quyền hoặc trạng thái tài khoản thay đổi,
    // tokenVersion được tăng để hỗ trợ vô hiệu hóa phiên cũ.
    @Column(nullable = false)
    private long tokenVersion = 0;

    // ==================================================
    // QUAN HỆ 2: USER - ROLE (N-N VỀ NGHIỆP VỤ)
    // ==================================================
    // Một User có thể được gán nhiều Role.
    // Một Role có thể được gán cho nhiều User.
    //
    // Role là Enum nên sử dụng @ElementCollection,
    // không sử dụng @ManyToMany giữa các Entity.
    //
    // Quan hệ bảng: users (1) - (N) user_roles.
    // user_id: ID tài khoản.
    // role_name: Tên vai trò.
    //
    // Set giúp tránh trùng lặp vai trò trong bộ nhớ.
    // UniqueConstraint giúp tránh trùng vai trò trong bảng.
    // BatchSize hỗ trợ tối ưu việc tải collection.
    // P1-04: Hỗ trợ RBAC đa vai trò.
    @ElementCollection(fetch = FetchType.EAGER)
    @BatchSize(size = 32)
    @CollectionTable(name = "user_roles", joinColumns = @JoinColumn(name = "user_id"),
        uniqueConstraints = @UniqueConstraint(columnNames = {"user_id", "role_name"}))
    @Enumerated(EnumType.STRING) @Column(name = "role_name", nullable = false, length = 48)
    private Set<Role> roles = new HashSet<>();

    // ==================================================
    // QUAN HỆ 3: USER - PERMISSION (N-N VỀ NGHIỆP VỤ)
    // ==================================================
    // Một User có thể được cấp nhiều Permission trực tiếp.
    // Một Permission có thể được cấp cho nhiều User.
    //
    // Permission là Enum, không phải Entity độc lập.
    // Quan hệ bảng:
    // users (1) - (N) user_permission_grants.
    //
    // Đây là tập quyền cấp trực tiếp cho tài khoản.
    // Quyền hiệu lực được xác định thêm bởi RolePermissions.
    // P1-04: Phân quyền chi tiết và quyền bổ sung.
    @ElementCollection(fetch = FetchType.EAGER)
    @BatchSize(size = 32)
    @CollectionTable(name = "user_permission_grants", joinColumns = @JoinColumn(name = "user_id"),
        uniqueConstraints = @UniqueConstraint(columnNames = {"user_id", "permission_name"}))
    @Enumerated(EnumType.STRING) @Column(name = "permission_name", nullable = false, length = 64)
    private Set<Permission> permissionGrants = new HashSet<>();

    // ==================================================
    // QUAN HỆ 4: USER - LOCATION (N-N VỀ PHÂN CÔNG)
    // ==================================================
    // Một User có thể được phân công nhiều địa điểm.
    // Một địa điểm có thể được phân công cho nhiều User.
    //
    // Chỉ lưu ID địa điểm thay vì liên kết Entity trực tiếp.
    // Giúp giảm sự phụ thuộc giữa các Microservice.
    //
    // Quan hệ bảng:
    // users (1) - (N) user_location_scopes.
    // P1-05: Giới hạn phạm vi truy cập theo địa điểm.
    @ElementCollection(fetch = FetchType.EAGER)
    @BatchSize(size = 32)
    @CollectionTable(name = "user_location_scopes", joinColumns = @JoinColumn(name = "user_id"))
    @Column(name = "location_id", nullable = false)
    private Set<Long> locationIds = new HashSet<>();

    // ==================================================
    // QUAN HỆ 5: USER - MACHINE (N-N VỀ PHÂN CÔNG)
    // ==================================================
    // Một User có thể được phân công nhiều máy.
    // Một máy có thể được phân công cho nhiều User.
    //
    // Ví dụ: Một kỹ thuật viên phụ trách nhiều máy xịt.
    // Identity chỉ lưu machineId, không sở hữu Entity Machine.
    //
    // Quan hệ bảng:
    // users (1) - (N) user_machine_scopes.
    //
    // AccessPolicy kiểm tra phạm vi máy được phép truy cập.
    // P1-05: Phân quyền theo máy được phân công.
    @ElementCollection(fetch = FetchType.EAGER)
    @BatchSize(size = 32)
    @CollectionTable(name = "user_machine_scopes", joinColumns = @JoinColumn(name = "user_id"))
    @Column(name = "machine_id", nullable = false)
    private Set<Long> machineIds = new HashSet<>();

    // ==================================================
    // CONSTRUCTOR - KHỞI TẠO ĐỐI TƯỢNG
    // ==================================================

    // Constructor không tham số phục vụ JPA/Hibernate.
    protected User() {}

    // Constructor có tham số để khởi tạo tài khoản mới.
    // Khởi tạo thông tin tài khoản và vai trò ban đầu.
    public User(String username, String email, String password, String fullName, Role role) {
        this.username = username;
        this.email = email;
        this.password = password;
        this.fullName = fullName;
        this.role = role;
        this.roles.add(role);
    }

    // ==================================================
    // GETTER - TRUY XUẤT THUỘC TÍNH
    // ==================================================
    // OOP - Encapsulation:
    // Cung cấp phương thức truy xuất các thuộc tính private.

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

    // Trả về danh sách vai trò được gán.
    public Set<Role> getRoles() { return roles == null ? Set.of() : roles; }

    // Trả về tập quyền được cấp trực tiếp.
    public Set<Permission> getPermissionGrants() { return permissionGrants == null ? Set.of() : permissionGrants; }

    // Trả về tập ID địa điểm được phân công.
    public Set<Long> getLocationIds() { return locationIds == null ? Set.of() : locationIds; }

    // Trả về tập ID máy được phân công.
    public Set<Long> getMachineIds() { return machineIds == null ? Set.of() : machineIds; }

    // ==================================================
    // SETTER - CẬP NHẬT THUỘC TÍNH
    // ==================================================
    // OOP - Encapsulation:
    // Đóng gói thao tác cập nhật trạng thái tài khoản.

    // Cập nhật thương hiệu của tài khoản.
    public void setTenantId(Long tenantId) { this.tenantId = tenantId; }

    // Kích hoạt hoặc vô hiệu hóa tài khoản và thu hồi phiên.
    public void setActive(boolean active) { this.active = active; revokeSessions(); }

    // Khóa hoặc mở khóa tài khoản và thu hồi phiên.
    public void setLocked(boolean locked) { this.locked = locked; revokeSessions(); }

    // Cập nhật trạng thái phê duyệt.
    // Chỉ thu hồi phiên khi trạng thái thực sự thay đổi.
    public void setPendingApproval(boolean pendingApproval) {
        if (this.pendingApproval != pendingApproval) {
            this.pendingApproval = pendingApproval;
            revokeSessions();
        }
    }

    // Đổi mật khẩu và thu hồi phiên đăng nhập cũ.
    public void setPassword(String hash) { this.password = hash; revokeSessions(); }

    // Đổi tên đăng nhập và thu hồi phiên đăng nhập cũ.
    public void setUsername(String username) { this.username = username; revokeSessions(); }

    // Cập nhật thông tin cá nhân.
    public void setEmail(String email) { this.email = email; }
    public void setFullName(String fullName) { this.fullName = fullName; }

    // ==================================================
    // P1-04: CẬP NHẬT VAI TRÒ VÀ QUYỀN HẠN
    // ==================================================

    // Đảm bảo tập vai trò không null và không rỗng.
    // Đồng bộ trường role tương thích cũ với tập roles.
    // Thu hồi phiên cũ sau khi cập nhật vai trò.
    //
    // OOP - Abstraction và Polymorphism:
    // Sử dụng interface Set và implementation HashSet.
    public void setRoles(Set<Role> roles) {
        if (roles == null || roles.isEmpty()) throw new IllegalArgumentException("At least one role is required");
        this.roles = new HashSet<>(roles);
        this.role = roles.stream().sorted().findFirst().orElseThrow();
        revokeSessions();
    }

    // Cập nhật tập quyền cấp trực tiếp và thu hồi phiên.
    public void setPermissionGrants(Set<Permission> grants) {
        this.permissionGrants = new HashSet<>(grants);
        revokeSessions();
    }

    // P1-05: Cập nhật phạm vi địa điểm được phân công.
    public void setLocationIds(Set<Long> ids) { this.locationIds = new HashSet<>(ids); revokeSessions(); }

    // P1-05: Cập nhật phạm vi máy được phân công.
    public void setMachineIds(Set<Long> ids) { this.machineIds = new HashSet<>(ids); revokeSessions(); }

    // ==================================================
    // P1-03: THU HỒI PHIÊN ĐĂNG NHẬP
    // ==================================================
    // Tăng tokenVersion khi thông tin bảo mật thay đổi.
    // Lớp xác thực đối chiếu phiên bản token để từ chối JWT cũ.
    // Không cần tạo bảng Session riêng trong Entity này.
    public void revokeSessions() { tokenVersion++; }
}

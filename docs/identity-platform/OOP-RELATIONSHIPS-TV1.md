# TV1 – Ghi chú OOP và đối chiếu yêu cầu

Nguồn đối chiếu: [phân công P1-01–P1-11](../../docs-assignment-notes.md), [phạm vi nhóm](../team-assignment.md), [Identity Platform](../identity-platform.md). Tài liệu phân công dẫn lại DOCX đề bài; chưa đối chiếu trực tiếp DOCX gốc, không coi bảng này là chứng nhận hoàn thành toàn bộ yêu cầu.

## Quan hệ OOP trong source

Các đường dẫn Java dưới đây tính từ `services/identity-service/src/main/java/com/scentstation/identity/`.

| File / điểm tìm | Quan hệ và cách giải thích |
|---|---|
| entity/User.java – role, roles | Association với giá trị enum; users 1:N user_roles, không phải @ManyToMany giữa Entity |
| entity/User.java – permissionGrants | Tập quyền cấp trực tiếp, users 1:N user_permission_grants |
| entity/User.java – tenantId | N:0..1 về nghiệp vụ, tham chiếu ID; không khẳng định FK vật lý |
| entity/User.java – locationIds, machineIds | Tập ID phân công; không ánh xạ Entity của Machine Service |
| entity/Role.java, rbac/Permission.java | Enum tên vai trò/quyền; không phải Entity hoặc lớp cha của User |
| rbac/RolePermissions.java – MATRIX | N:N giữa role và permission về nghiệp vụ, triển khai Map/Set |
| tenant/Tenant.java – Status | Enum trạng thái thương hiệu |
| audit/AuditEvent.java – actorId, tenantId, targetId | Tham chiếu ID; actor/tenant có thể null; không phải association JPA |
| rbac/AccountPrincipal.java – from(User) | Dependency với User và RolePermissions; principal là record, không phải Entity |
| rbac/AccessPolicy.java – has, tenant, scope | Dependency với principal và ma trận quyền; kiểm tra tenant/máy/địa điểm |
| repository/UserRepository.java, tenant/TenantRepository.java, audit/AuditRepository.java | Inheritance giữa interface Spring Data; repository thao tác Entity tương ứng |
| config/JwtAuthenticationFilter.java | Inheritance từ OncePerRequestFilter; sử dụng JwtService và repository |
| tenant/TenantProfileCache.java, RedisTenantProfileCache.java | Interface và realization (implements); trừu tượng, đa hình |
| Controller và Service | Association qua dependency injection; không gán composition nếu vòng đời không do lớp sở hữu quản lý |
| User.java – private, setRoles, revokeSessions | Đóng gói trạng thái, kiểm tra đầu vào và tăng phiên bản token; getter collection hiện vẫn trả tập có thể sửa |
| API Gateway – GatewayRateLimitFilter, GatewayTrustBoundaryFilter | Realization GlobalFilter/Ordered |
| API Gateway – GatewayRateLimitStore, RedisGatewayRateLimitStore, TrustedRateLimitIdentityResolver | Trừu tượng, realization, đa hình qua interface; Redis và HTTP là dependency hạ tầng |

## Đối chiếu nhiệm vụ

| Task | Điểm trình bày | Giới hạn |
|---|---|---|
| P1-01 | Tenant, TenantController, TenantService, TenantRepository | Quản lý thương hiệu |
| P1-02 | User, AccountAdminService, AdminUserController | Vòng đời tài khoản, trạng thái duyệt |
| P1-03 | AuthController, AuthService, JwtService, JwtAuthenticationFilter, LoginAttemptSecurity | JWT và giới hạn login; không suy ra refresh-token riêng hay luồng kiosk ẩn danh hoàn chỉnh |
| P1-04 | Role, Permission, RolePermissions, AccountPrincipal, AccessPolicy | VIEWER được nhắc trong phân công nhưng enum hiện không có; ADMIN/STAFF là legacy không có quyền mặc định. Không đồng nhất quyền được sử dụng và quyền được cấp lại |
| P1-05 | User.tenantId/locationIds/machineIds, AccessPolicy.tenant/scope | Kiểm soát phạm vi Identity; quyền thực tế từng service cần kiểm thử riêng |
| P1-06 | Permission nhóm PLATFORM_* và TENANT_MANAGE | Tên permission không chứng minh mọi API cấu hình nền tảng đã triển khai |
| P1-07 | API Gateway application.yml, các filter | Định tuyến và CORS; kiểm chứng runtime riêng |
| P1-08 | JwtAuthenticationFilter, GatewayTrustBoundaryFilter, TrustedRateLimitIdentityResolver | Hợp đồng xác thực liên service; không chứng nhận TLS mọi kết nối |
| P1-09 | AuditEvent, AuditService, AuditRepository, AuditController | Audit Identity; không suy ra audit tập trung mọi service |
| P1-10 | Permission.NOTIFICATION_*, hợp đồng với Notification Service | Không nhận công lao toàn bộ Notification Service; kiểm chứng delivery riêng |
| P1-11 | docs/api-conventions.md, scripts/Test-IdentityPlatform.ps1, test Identity/Gateway | Tài liệu và kiểm thử; kết quả live cần ghi riêng |

Phần mở rộng: Console TV1, Redis cache/rate limit, PendingApprovalSchemaMigration, kiểm thử bảo mật/hồi quy. Ghi chú chỉ giải thích implementation hiện có, không thay đổi logic, enum, mapping JPA hoặc schema.

## Khi báo cáo

User là Entity trung tâm. Role và Permission là enum, các tập hợp lưu bằng ElementCollection. Tenant/Location/Machine được tham chiếu bằng ID; không phải mọi liên kết nghiệp vụ là association JPA. Repository kế thừa interface; filter JWT kế thừa lớp framework; implementation Redis thực hiện interface cache/rate limit. Controller dùng Service qua DI. Hệ thống kiểm tra quyền và phạm vi dựa trên principal đã xác thực, không chỉ dựa trên sơ đồ dữ liệu.

Không khẳng định FK thực tế hoặc mọi yêu cầu đã đạt nếu chưa kiểm tra schema/test. Các chú thích không thay thế kết quả kiểm thử.

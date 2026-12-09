# Kiểm chứng cấu trúc package TV1

```text
com.scentstation.identity
├── cache
├── config
├── controller
├── dto
│   ├── request
│   └── response
├── entity
├── exception
├── migration
├── repository
├── security
│   ├── jwt
│   └── rbac
├── service
├── util
└── IdentityServiceApplication.java

com.scentstation.gateway
├── exception
├── filter
├── security
├── store
└── ApiGatewayApplication.java
```

Gateway sử dụng Spring Cloud Gateway WebFlux. Filter dùng kiểu reactive. Redis store lấy ReactiveStringRedisTemplate, introspection dùng WebClient. Các class ứng dụng giữ nguyên package gốc để Spring scan các package con.

Các controller Identity gọi lớp service trên các luồng account, auth, tenant và audit. DTO chia theo chiều request/response. AuthService, TenantService và AccountAdminService là lớp nghiệp vụ cụ thể. AccountResponse còn chứa hàm mapping; việc tách mapper chuyên biệt chưa thực hiện. Các collection được đóng gói bằng bản sao bất biến. Cần đo tải SQL trước khi quyết định đổi kiểu fetch.

```mermaid
classDiagram
    AuthController --> AuthService
    AdminUserController --> AccountAdminService
    AuthService --> UserRepository
    AccountAdminService --> AccessPolicy
    JwtAuthenticationFilter --> JwtService
    JwtAuthenticationFilter --> UserRepository
    AccessPolicy --> RolePermissions
    GatewayRateLimitFilter --> RateLimitIdentityResolver
    GatewayRateLimitFilter --> GatewayRateLimitStore
    RateLimitIdentityResolver <|.. TrustedRateLimitIdentityResolver
    GatewayRateLimitStore <|.. RedisGatewayRateLimitStore
```

## RolePermissions hiện tại

| Role | Default permissions |
|---|---|
| PLATFORM_SUPER_ADMIN | Tất cả quyền |
| BRAND_ADMIN | `BRAND_PROFILE_READ`, `BRAND_PROFILE_EDIT`, `BRAND_USER_MANAGE`, `BRAND_ROLE_MANAGE`, `CATALOG_READ`, `CATALOG_MANAGE`, `CAMPAIGN_MANAGE`, `LOCATION_READ`, `LOCATION_MANAGE`, `MACHINE_READ`, `MACHINE_CONTROL`, `MACHINE_CONFIGURE`, `ORDER_READ`, `ORDER_REVIEW`, `REFUND_REQUEST`, `INVENTORY_READ`, `INVENTORY_MANAGE`, `MAINTENANCE_READ`, `MAINTENANCE_MANAGE`, `ALERT_READ`, `ALERT_MANAGE`, `REPORT_READ`, `REPORT_EXPORT`, `AUDIT_READ`, `NOTIFICATION_READ`, `NOTIFICATION_CONFIGURE` |
| OPERATIONS_MANAGER | `BRAND_PROFILE_READ`, `LOCATION_READ`, `MACHINE_READ`, `MACHINE_CONTROL`, `ORDER_READ`, `ORDER_REVIEW`, `REFUND_REQUEST`, `INVENTORY_READ`, `MAINTENANCE_READ`, `MAINTENANCE_MANAGE`, `ALERT_READ`, `ALERT_MANAGE`, `REPORT_READ`, `NOTIFICATION_READ` |
| TECHNICIAN | `MACHINE_READ`, `MAINTENANCE_READ`, `MAINTENANCE_MANAGE`, `ALERT_READ`, `INVENTORY_READ`, `NOTIFICATION_READ` |
| INVENTORY_STAFF | `CATALOG_READ`, `MACHINE_READ`, `INVENTORY_READ`, `INVENTORY_MANAGE`, `ALERT_READ`, `NOTIFICATION_READ`, `REPORT_READ` |
| CUSTOMER | `KIOSK_BROWSE`, `KIOSK_ORDER` |

RolePermissions.allowed áp dụng thêm các giới hạn HIGH_RISK và PLATFORM_ONLY.

## Ghi chú tiếng Việt ngày 06/12/2026

Git xác nhận `2b95c96`, `9d07162`, `ff91d4b`, `f952f03`, `a689d29` và `c934031` đều là tổ tiên của HEAD. Ghi chú AccessPolicy, Tenant và AuditEvent còn nguyên văn sau khi di chuyển package. Ghi chú Role, RolePermissions và User giữ giải thích OOP, enum, quan hệ N–N và ánh xạ JPA. Các đoạn nói về ADMIN/STAFF và fallback đã được cập nhật theo logic mới.

## Luồng cấp và kiểm tra quyền

```mermaid
sequenceDiagram
    participant Client
    participant Gateway
    participant Service as Downstream
    participant Identity
    participant DB as MySQL Identity
    Client->>Gateway: Bearer JWT
    Gateway->>Identity: Introspection riêng cho rate limit
    Identity->>DB: Nạp account, tenant, version và user_roles
    Identity-->>Gateway: Principal hiện tại hoặc lỗi xác thực
    Gateway->>Service: Bearer và X-Request-Id do Gateway tạo
    Service->>Identity: Introspection cho chính sách downstream
    Identity->>DB: Đọc lại version và quyền
    Identity-->>Service: Principal hiện tại hoặc lỗi xác thực
```

Các lời gọi nội bộ dùng INTERNAL_SERVICE_KEY. Gateway không cache kết quả cấp quyền qua nhiều request. API đăng ký nhân viên hai bước tạo account UNASSIGNED, sau đó nhận yêu cầu role hợp lệ và chuyển sang PENDING_APPROVAL. Trong thời gian chờ, `roles` hiệu lực trống. Sau duyệt, role trong collection trở thành quyền hiệu lực khi account active. Từ chối khóa và bỏ role đang đề nghị. Trường `role` cũ trong AuthResponse và token còn hỗ trợ chuỗi STAFF, còn `roles` chỉ chứa enum nghiệp vụ.

## Phase 3

`identity.config.ApiDocsSecurityConfig` và `gateway.config.ApiDocsSecurityConfig` tách policy HTTP Basic của tài liệu khỏi business API. `gateway.config.ManagementSecurityConfig` quản lý Actuator, dùng client introspection hiện có để kiểm tra Platform Super Admin. `identity.security.PasswordInput` tập trung giới hạn byte khi ghi bcrypt và giữ các ràng buộc DTO của từng API.

```mermaid
classDiagram
  GatewayManagementSecurityConfig --> TrustedRateLimitIdentityResolver
  IdentityApiDocsSecurityConfig --> OpenAPI
  GatewayApiDocsSecurityConfig --> SecurityWebFilterChain
  AuthService --> PasswordInput
  AccountAdminService --> PasswordInput
  AuthService --> AuditService
```

Rà soát SOLID/OOP tập trung vào ranh giới trách nhiệm trên. Chưa thay đổi cách nạp bốn collection EAGER khi chưa đo số truy vấn và kiểm tra tải. Không bổ sung role nghiệp vụ hay đổi quan hệ JPA trong Phase 3.

## Phase 4 · kiểm kê class và trách nhiệm

Kiểm kê 69 file Java chính, gồm 57 Identity và 12 Gateway. Package gốc mỗi module có lớp khởi động.

| Module / package | Số file | Trách nhiệm đã đối chiếu |
|---|---:|---|
| Identity `config` | 2 | Security chain servlet và cấu hình OpenAPI |
| Identity `controller` | 7 | HTTP công khai, nghiệp vụ và nội bộ; kiểm tra quyền qua SecurityConfig/AccessPolicy |
| Identity `dto.request`, `dto.response` | 10, 6 | Kiểm tra đầu vào và mô hình trả về; chuyển đổi DTO nhỏ được đặt ở factory `from` |
| Identity `entity` | 5 | Ba entity lưu trữ và hai enum nghiệp vụ; collection trả snapshot bất biến |
| Identity `exception`, `repository` | 1, 3 | Chuẩn hóa lỗi servlet; truy vấn dữ liệu theo thực thể |
| Identity `security`, `security.jwt`, `security.rbac` | 2, 2, 4 | Mật khẩu và giới hạn đăng nhập; phát hành/xác minh JWT; principal, quyền và phạm vi |
| Identity `service`, `util` | 7, 1 | Use case, query criteria và xuất audit CSV |
| Identity `cache`, `migration` | 3, 3 | Hợp đồng cache Redis; backfill không phá dữ liệu và bootstrap |
| Gateway `config`, `filter`, `security` | 2, 2, 2 | Chuỗi bảo vệ docs/metrics; trust boundary và rate limit; client Identity |
| Gateway `exception`, `store` | 3, 2 | Lỗi framework/rate-limit; hợp đồng Redis và thực thi |

Các lớp service hiện có implementation cụ thể được dùng qua constructor DI. `service.impl` và mapper riêng sẽ chỉ hữu ích khi có hợp đồng service thứ hai hoặc phép ánh xạ phức tạp. Mục tiêu dọn Phase 4 là bỏ import cùng package, bỏ sao chép lặp của getter đã bất biến và giữ read transaction cho danh sách/chi tiết. Không mất chú thích Việt trong sáu lớp nguồn cần bảo toàn.

```mermaid
classDiagram
    AccountAdminService --> UserRepository
    AccountAdminService --> AccountResponse
    AccountResponse --> User
    JwtAuthenticationFilter --> AccountPrincipal
    AccountPrincipal --> RolePermissions
    GatewayTrustBoundaryFilter --> GatewayErrorResponse
    GatewayRateLimitFilter --> GatewayErrorResponse
    GatewayRateLimitFilter --> RateLimitIdentityResolver
    GatewayRateLimitFilter --> GatewayRateLimitStore
    TrustedRateLimitIdentityResolver ..|> RateLimitIdentityResolver
    RedisGatewayRateLimitStore ..|> GatewayRateLimitStore
    GatewayErrorAttributes --|> DefaultErrorAttributes
```

Đối chiếu `git ls-tree -r 2b95c96` với các file hiện tại xác nhận 62/62 file Java có đúng một đích sau di chuyển theo module và cây main/test. Giữ nguyên 12 commit, gồm sáu commit ngày 29/11/2026 và sáu commit ngày 06/12/2026.

## Nghiệm thu lại cấu trúc

Kiểm tra cơ học 69/69 file Java chính xác nhận mỗi khai báo `package` khớp đường dẫn trên đĩa. Gateway hiện có ba lớp xử lý lỗi, bao gồm `GatewayErrorResponse` dùng chung cho trust boundary và rate limiter. Hai filter được Spring Cloud Gateway thực thi theo thứ tự, không gọi trực tiếp nhau.

## Kiểm toán bàn giao

Đã đối chiếu khai báo và trách nhiệm của 57 lớp Identity, 12 lớp Gateway. `dto.request.TenantProfile` là payload hồ sơ dùng chung trong request tạo và sửa tenant. `AccountSearch` và `AuditSearch` chứa tiêu chí dùng trong use case tìm kiếm. `cache` và `store` chứa hai hợp đồng Redis riêng theo module. Các lựa chọn này giữ nguyên trong đợt bàn giao. Đã rà soát DI qua constructor, ranh giới giữa HTTP, policy, persistence và cấu hình.

So sánh với sáu commit ngày 06/12/2026 theo lớp đích. `AccessPolicy` giữ nguyên 44 dòng chú thích tiếng Việt, `Tenant` 27 và `AuditEvent` 30. `RolePermissions`, `Role` và `User` cập nhật các giải thích về ADMIN/STAFF legacy, bảng `user_roles`, trạng thái chờ duyệt và nguồn quyền hiệu lực. Giữ các giải thích hợp lệ về OOP, quan hệ User–Tenant, User–Role, Role–Permission, collection scope và audit.

Class Diagram [PNG HD](diagrams/TV1-CLASS-DIAGRAM.png) và [Draw.io chỉnh sửa được](diagrams/TV1-CLASS-DIAGRAM.drawio).

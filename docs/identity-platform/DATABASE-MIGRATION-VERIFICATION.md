# Kiểm chứng schema và migration Identity

Phase 2 bổ sung `RoleCollectionMigration.customize`. Migration dùng MySQL advisory lock và một lệnh INSERT có điều kiện. Nếu account đã có bản ghi trong `user_roles` thì giữ nguyên tập đó. Nếu tập chưa có bất kỳ bản ghi nào, chỉ sao chép giá trị chính thức đã tồn tại trong `users.role`. ADMIN và STAFF không được chèn. Các chuỗi legacy hiện có được giữ ở database và bị lọc khi xây dựng tập vai trò và principal.

`users.role` vẫn được ghi để tương thích schema cũ. Runtime dùng `user_roles` làm nguồn role nghiệp vụ. Giá trị STAFF trong trường API `role` là chuỗi tương thích dành cho account chưa có role hiệu lực hoặc đang chờ duyệt. Principal loại toàn bộ grant và scope của account không có role hiệu lực.

`RoleCollectionMigrationIntegrationTest` chạy với MySQL 8.4 trong database mới `tv1_role_fixture`. Fixture có chín account, gồm ADMIN, STAFF, sáu role chính thức và một account đa vai trò có cột scalar mâu thuẫn. Gọi migration hai lần giữ chín account, chín assignment và không thêm BRAND_ADMIN cho account đa vai trò. Fixture này kiểm tra logic chèn và PK, FK, unique trên hai bảng liên quan. Schema production và dữ liệu thật không được dùng để kiểm thử.

`PendingApprovalSchemaMigration.customize` tiếp tục xử lý bổ sung cột pending_approval khi thiếu. Năm test mock JDBC hiện có kiểm tra migration đó. Việc xác minh toàn bộ schema JPA, dữ liệu grant và scope cần fixture mở rộng.

Identity sở hữu schema MySQL của mình. Gateway dùng Redis cho rate limiting và không có JPA. Location và machine được tham chiếu bằng ID.

```mermaid
erDiagram
    users ||--o{ user_roles : contains
    users ||--o{ user_permission_grants : contains
    users ||--o{ user_location_scopes : assigns
    users ||--o{ user_machine_scopes : assigns
    brand_tenants o|..o{ users : "tenant_id logical reference"
    users {
        bigint id PK
        bit active
        varchar email UK
        varchar full_name
        enum role
        bit locked
        varchar password
        bit pending_approval
        bigint tenant_id
        bigint token_version
        varchar username UK
    }
    brand_tenants {
        bigint id PK
        varchar code UK
        varchar contact_email
        varchar contact_phone
        varchar description
        varchar kiosk_content
        varchar logo_url
        varchar name
        enum status
    }
    identity_audit_events {
        bigint id PK
        varchar action
        bigint actor_id
        varchar after_state
        varchar before_state
        datetime occurred_at
        varchar outcome
        varchar target_id
        varchar target_type
        bigint tenant_id
    }
    user_roles {
        bigint user_id PK,FK
        enum role_name PK
    }
    user_permission_grants {
        bigint user_id PK,FK
        enum permission_name PK
    }
    user_location_scopes {
        bigint user_id PK,FK
        bigint location_id PK
    }
    user_machine_scopes {
        bigint user_id PK,FK
        bigint machine_id PK
    }
```

Sau docker restart MySQL của lượt test, truy vấn xác nhận 9 account và 9 assignment. SHOW CREATE TABLE xác nhận InnoDB, PK users(id), khóa UNIQUE user_roles(user_id, role_name) và FK user_roles(user_id) tới users(id).

Ngoài fixture hai bảng, đã kiểm tra schema đầy đủ do bản 2b95c96 tạo trên MySQL test. Bản hiện tại khởi động trên cùng schema và xác thực thành công account STAFF cũ ở trạng thái UNASSIGNED. Hai cột role giữ định nghĩa ENUM MySQL tương thích với schema cơ sở, còn Java ánh xạ chuỗi để tách dữ liệu legacy khỏi enum nghiệp vụ.

## Phase 3

Fixture ADMIN/STAFF lưu quyền, tenant và phạm vi thực tế. So sánh từng dòng trước và sau hai lần migration xác nhận các bảng account, permission grant, location scope và machine scope giữ nguyên. Bản mới dùng lại schema đầy đủ do baseline tạo, STAFF cũ đăng nhập thành UNASSIGNED nhưng ba API platform, brand và audit trả 403 qua Gateway. Sau restart MySQL, số liệu trước và sau khớp 3 account, 2 assignment và 1 CUSTOMER_REGISTERED.

Lượt cuối tạo cả ADMIN và STAFF trên schema baseline test. Sau nâng cấp, cả hai giữ account, đăng nhập 200 với UNASSIGNED và roles rỗng. ADMIN bị 403 khi gọi API platform. Sau restart MySQL, các số liệu trùng với trước restart gồm 6 account, 5 bản ghi role và 2 sự kiện CUSTOMER_REGISTERED.

Lượt mở rộng vòng đời thêm tài khoản và tenant fixture. Restart kiểm tra kết quả trước/sau cùng là 8 account, 7 assignment và 2 sự kiện CUSTOMER_REGISTERED.

## Phase 4 · SRS và schema quan sát trên MySQL 8.4

Schema thực tế sau nâng cấp và restart có **7 bảng**. Dưới đây là định nghĩa logic đối chiếu từ information_schema, dùng tên theo schema. Dấu `?` đánh dấu cột nhận NULL.

| Bảng | Cột | PK, unique và index | FK vật lý |
|---|---|---|---|
| `users` | `id BIGINT`, `active BIT(1)`, `email VARCHAR(160)`, `full_name VARCHAR(120)`, `locked BIT(1)`, `password VARCHAR(255)`, `pending_approval BIT(1)`, `role ENUM`, `tenant_id BIGINT?`, `token_version BIGINT`, `username VARCHAR(80)` | PK `id`; unique `email`, unique `username` | Không có |
| `brand_tenants` | `id BIGINT`, `code VARCHAR(64)`, `name VARCHAR(160)`, `status ENUM('ACTIVE','SUSPENDED')`, `contact_email VARCHAR(160)?`, `contact_phone VARCHAR(40)?`, `description VARCHAR(2000)?`, `kiosk_content VARCHAR(3000)?`, `logo_url VARCHAR(1024)?` | PK `id`; unique `code` | Không có |
| `identity_audit_events` | `id BIGINT`, `action VARCHAR(80)`, `actor_id BIGINT?`, `after_state VARCHAR(1000)?`, `before_state VARCHAR(1000)?`, `occurred_at DATETIME(6)`, `outcome VARCHAR(20)`, `target_id VARCHAR(160)?`, `target_type VARCHAR(80)`, `tenant_id BIGINT?` | PK `id`; index `idx_identity_audit_tenant_time(tenant_id, occurred_at)` | Không có |
| `user_roles` | `user_id BIGINT`, `role_name ENUM` | PK ghép `(user_id, role_name)` | `user_id → users.id` |
| `user_permission_grants` | `user_id BIGINT`, `permission_name ENUM` | PK ghép `(user_id, permission_name)` | `user_id → users.id` |
| `user_location_scopes` | `user_id BIGINT`, `location_id BIGINT` | PK ghép `(user_id, location_id)` | `user_id → users.id` |
| `user_machine_scopes` | `user_id BIGINT`, `machine_id BIGINT` | PK ghép `(user_id, machine_id)` | `user_id → users.id` |

Mỗi user có từ 0 đến nhiều dòng trong bốn collection. Tenant đi qua ánh xạ logic N–1 tùy chọn trong JPA, không có FK MySQL. Các ID location và machine tham chiếu nghiệp vụ ngoài service. Cột role scalar và collection vật lý vẫn chấp nhận ADMIN/STAFF để bảo toàn dữ liệu. Tầng cấp quyền chỉ dùng sáu role chính thức từ collection. Account Status tính từ `active`, `locked`, `pending_approval` và trạng thái đã được gán role. Mỗi thay đổi cần thu hồi quyền tăng `token_version`, sau đó introspection đọc lại bản ghi hiện tại. Không phát sinh DDL nghiệp vụ Phase 4.

## Nghiệm thu Phase 4 · Vòng đời JWT và tài khoản

```mermaid
flowchart TD
    L[Đăng nhập thành công] --> J[JWT có thời hạn và token version]
    J --> G[Gateway xác minh qua Identity cho rate limiting]
    G --> I[Identity kiểm tra chữ ký, hạn, trạng thái và version hiện tại]
    I -->|Bearer bị từ chối| U[Gateway dùng IP cho rate limiting]
    U --> X[Downstream từ chối JWT trên API bảo vệ với HTTP 401]
    I -->|Hợp lệ| D[Downstream xác thực và kiểm tra quyền, tenant và scope]
    R[Logout hoặc thay đổi dẫn đến thu hồi] --> V[Tăng token_version]
    V --> I
```

Kết quả Introspection chỉ được chia sẻ trong một exchange của Gateway. Downstream vẫn xác thực độc lập, có thể dùng Introspection, `/api/auth/me` hoặc API ủy quyền chuyên biệt. JWT đã hết hạn hoặc mang version cũ bị từ chối ở yêu cầu tiếp theo.

```mermaid
stateDiagram-v2
    [*] --> ACTIVE: Đăng ký CUSTOMER hoặc cấp quyền trực tiếp
    [*] --> UNASSIGNED: Đăng ký nhân viên hoặc ADMIN/STAFF legacy không có role hiệu lực
    [*] --> PENDING_APPROVAL: Direct staff registration
    UNASSIGNED --> PENDING_APPROVAL: Gửi yêu cầu vai trò
    PENDING_APPROVAL --> ACTIVE: Duyệt
    PENDING_APPROVAL --> LOCKED: Từ chối
    ACTIVE --> UNASSIGNED: Bỏ toàn bộ vai trò hiệu lực
    ACTIVE --> LOCKED: Khóa
    ACTIVE --> DISABLED: Vô hiệu hóa
```

Trạng thái hiển thị được tính theo thứ tự `LOCKED → PENDING_APPROVAL → DISABLED → UNASSIGNED → ACTIVE`. Role ADMIN và STAFF legacy được giữ trong dữ liệu tương thích. Principal UNASSIGNED không có role, grant hay phạm vi nghiệp vụ hiệu lực.

## DDL nghiệm thu trích trực tiếp từ MySQL 8.4

Fixture `tv1_flow_identity` được tạo riêng và chạy bằng JAR Identity của working tree. Mỗi khối `CREATE TABLE` dưới đây là kết quả nguyên văn từ `SHOW CREATE TABLE`. Bốn FK vật lý đều tham chiếu `users.id` từ bốn bảng collection. Chỉ số `AUTO_INCREMENT` là giá trị tức thời của fixture.

Kiểm đếm độc lập trong `information_schema.KEY_COLUMN_USAGE`, lọc theo `TABLE_SCHEMA = DATABASE()` và `REFERENCED_TABLE_NAME IS NOT NULL`, trả `TV1_FK=4`. Kết quả này khớp bốn khai báo `FOREIGN KEY` trong DDL.

```sql
CREATE TABLE `brand_tenants` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `code` varchar(64) NOT NULL,
  `contact_email` varchar(160) DEFAULT NULL,
  `contact_phone` varchar(40) DEFAULT NULL,
  `description` varchar(2000) DEFAULT NULL,
  `kiosk_content` varchar(3000) DEFAULT NULL,
  `logo_url` varchar(1024) DEFAULT NULL,
  `name` varchar(160) NOT NULL,
  `status` enum('ACTIVE','SUSPENDED') NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UKsle46f3kwiheq6a3cyodck35n` (`code`)
) ENGINE=InnoDB AUTO_INCREMENT=3 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci

CREATE TABLE `identity_audit_events` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `action` varchar(80) NOT NULL,
  `actor_id` bigint DEFAULT NULL,
  `after_state` varchar(1000) DEFAULT NULL,
  `before_state` varchar(1000) DEFAULT NULL,
  `occurred_at` datetime(6) NOT NULL,
  `outcome` varchar(20) NOT NULL,
  `target_id` varchar(160) DEFAULT NULL,
  `target_type` varchar(80) NOT NULL,
  `tenant_id` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_identity_audit_tenant_time` (`tenant_id`,`occurred_at`)
) ENGINE=InnoDB AUTO_INCREMENT=20 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci

CREATE TABLE `user_location_scopes` (
  `user_id` bigint NOT NULL,
  `location_id` bigint NOT NULL,
  PRIMARY KEY (`user_id`,`location_id`),
  CONSTRAINT `FK4p8cwfd6e3e3uj87k3rg8g3ur` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci

CREATE TABLE `user_machine_scopes` (
  `user_id` bigint NOT NULL,
  `machine_id` bigint NOT NULL,
  PRIMARY KEY (`user_id`,`machine_id`),
  CONSTRAINT `FKpvb9mg80dfgu6bdx0uvctcf51` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci

CREATE TABLE `user_permission_grants` (
  `user_id` bigint NOT NULL,
  `permission_name` enum('ALERT_MANAGE','ALERT_READ','AUDIT_READ','BRAND_PROFILE_EDIT','BRAND_PROFILE_READ','BRAND_ROLE_MANAGE','BRAND_USER_MANAGE','CAMPAIGN_MANAGE','CATALOG_MANAGE','CATALOG_READ','DEVICE_ACCESS_REVOKE','DIAGNOSTIC_SPRAY','INVENTORY_ADJUST','INVENTORY_MANAGE','INVENTORY_READ','KIOSK_BROWSE','KIOSK_ORDER','LOCATION_MANAGE','LOCATION_READ','MACHINE_CONFIGURE','MACHINE_CONTROL','MACHINE_READ','MAINTENANCE_MANAGE','MAINTENANCE_READ','NOTIFICATION_CONFIGURE','NOTIFICATION_READ','ORDER_READ','ORDER_REVIEW','PLATFORM_AUDIT_READ','PLATFORM_CONFIG_MANAGE','PLATFORM_REPORT_READ','PLATFORM_ROLE_MANAGE','REFUND_APPROVE','REFUND_REQUEST','REPORT_EXPORT','REPORT_READ','TENANT_MANAGE') NOT NULL,
  PRIMARY KEY (`user_id`,`permission_name`),
  CONSTRAINT `FKllpp3qitl72kit20fgcu7oj0a` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci

CREATE TABLE `user_roles` (
  `user_id` bigint NOT NULL,
  `role_name` enum('ADMIN','BRAND_ADMIN','CUSTOMER','INVENTORY_STAFF','OPERATIONS_MANAGER','PLATFORM_SUPER_ADMIN','STAFF','TECHNICIAN') NOT NULL,
  PRIMARY KEY (`user_id`,`role_name`),
  CONSTRAINT `FKhfh9dx7w3ubf1co1vdev94g3f` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci

CREATE TABLE `users` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `active` bit(1) NOT NULL,
  `email` varchar(160) NOT NULL,
  `full_name` varchar(120) NOT NULL,
  `role` enum('ADMIN','BRAND_ADMIN','CUSTOMER','INVENTORY_STAFF','OPERATIONS_MANAGER','PLATFORM_SUPER_ADMIN','STAFF','TECHNICIAN') NOT NULL,
  `locked` bit(1) NOT NULL,
  `password` varchar(255) NOT NULL,
  `pending_approval` bit(1) NOT NULL DEFAULT b'0',
  `tenant_id` bigint DEFAULT NULL,
  `token_version` bigint NOT NULL,
  `username` varchar(80) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `UK6dotkott2kjsp8vw4d0m25fb7` (`email`),
  UNIQUE KEY `UKr43af9ap4edm43mmtq01oddj6` (`username`)
) ENGINE=InnoDB AUTO_INCREMENT=7 DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
```

## Đối chiếu khi bàn giao

[ERD PNG HD](diagrams/IDENTITY-ERD.png) và [ERD Draw.io](diagrams/IDENTITY-ERD.drawio) lấy cột, kiểu, PK, unique và nullable trực tiếp từ bảy phần DDL ở trên. Bốn cạnh vật lý đi từ `users.id` đến bốn collection. Ánh xạ `users.tenant_id` là quan hệ logic tùy chọn. Các enum đầy đủ và tên constraint nằm trong DDL.

Đăng ký nhân viên còn hỗ trợ đường trực tiếp vào `PENDING_APPROVAL` với `active=false` và đường hai bước qua `UNASSIGNED` với `active=true`. Trạng thái chờ duyệt không có quyền nghiệp vụ hiệu lực. Duyệt bật active và bỏ pending. Từ chối bỏ pending, khóa, vô hiệu hóa và xóa role/grant/scope đã đề nghị. Thay đổi trạng thái, username, mật khẩu, role, grant, scope hoặc logout làm JWT cũ mất hiệu lực qua `token_version`. JWT filter so phiên bản với MySQL và kiểm tra trạng thái tenant.

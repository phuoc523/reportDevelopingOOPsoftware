# Phase 4.1 · Kiểm chứng tương thích & chạy Web thực tế

Nhánh: `cleanup/phung-identity-platform` · Commit nền: `17bbb41` · Không sửa code module thành viên khác, `docker-compose.yml`, `.env`, `JWT_SECRET`, database hay volumes hiện có.

## 1. Phân tích & giải pháp tương thích `users.pending_approval` với database BE-FE cũ

- **Hiện trạng đo được trên `scentstation-local-identity-db-1` (BE-FE)**: Truy vấn chỉ đọc `information_schema.columns` xác nhận bảng `users` có 10 cột (`id`, `active`, `email`, `full_name`, `locked`, `password`, `role`, `tenant_id`, `token_version`, `username`) và **chưa có cột `pending_approval`**.
- **Vì sao không thể bỏ mapping `pending_approval` trong Identity Service**: [User.java](../../services/identity-service/src/main/java/com/scentstation/identity/entity/User.java) ánh xạ `@Column(name = "pending_approval", nullable = false, columnDefinition = "bit(1) default 0")` để lưu trạng thái nhân viên chờ duyệt. Nếu xóa bỏ thuộc tính này hoặc vô hiệu hóa kiểm tra, luồng phê duyệt nhân viên và bảo mật sẽ bị mất.
- **Giải pháp đề xuất (không đụng DB hiện tại trước khi được duyệt)**:
  1. **Mặc định `ddl-auto: update`** (đang cấu hình sẵn trong [application.yml](../../services/identity-service/src/main/resources/application.yml)): Khi khởi động lần đầu trên database BE-FE cũ, Hibernate tự bổ sung `pending_approval bit(1) not null default 0`. Toàn bộ tài khoản cũ mặc định có `pending_approval = 0`, giữ nguyên đăng nhập và phân quyền.
  2. **Nếu vận hành với `ddl-auto=validate`**: Cần phê duyệt trước 1 câu migration tường minh trước khi triển khai `identity-service` mới:
     `ALTER TABLE users ADD COLUMN pending_approval BIT(1) NOT NULL DEFAULT 0;`

## 2. Kiểm thử nâng cấp trên bản sao database cô lập (`tmpfs`)

- Sao lưu chỉ đọc `scentstation_identity` từ `scentstation-local-identity-db-1` (`21,220` bytes) và nạp vào MySQL 8.4 cô lập (`--tmpfs /var/lib/mysql`) cùng Redis 7.4 cô lập.
- Build JAR mới từ commit `17bbb41` (`identity-service-0.0.1-SNAPSHOT.jar` và `api-gateway-0.0.1-SNAPSHOT.jar`).
- **Kết quả trước → sau khi khởi động Identity Service (`17bbb41`)**:
  - Trước nâng cấp: `users = 12`, `has_pending_approval = 0`.
  - Sau nâng cấp: cột `pending_approval` được tạo với kiểu `bit(1) NOT NULL DEFAULT b'0'`; `12/12` tài khoản cũ giữ nguyên `pending_approval = 0`.
  - `GET /api/auth/tenants` → `200` (`3` tenant).
  - Đăng nhập + `/api/auth/me` cho các tài khoản BE-FE cũ (`platform.admin`, `brand.admin`, `chanel.admin`, `scent.ops`) → **200**, đúng vai trò (`PLATFORM_SUPER_ADMIN`, `BRAND_ADMIN`, `OPERATIONS_MANAGER`).
  - Luồng duyệt nhân viên mới: `register-staff-account` → `staff-role-request` (`pending.roles = STAFF`) → `brand.admin` duyệt `/api/brand/users/{id}/approve` (`pendingApproval = false`) → đăng nhập lại nhận `TECHNICIAN` → **PASS**.

## 3. Kiểm thử Unit/Integration, Full System, MQTT & Web thực tế

- **Maven Test (`17bbb41`)**:
  - `identity-service`: **64/64 PASS** (0 failures, 0 errors, 0 skipped).
  - `api-gateway`: **19/19 PASS** (0 failures, 0 errors, 0 skipped).
  - **Tổng**: **83/83 PASS**.
- **Giao diện Web thật (`scentstation-local`)**:
  - Admin Web (`http://127.0.0.1:7514/`): **HTTP 200**, đăng nhập `POST /api/auth/login` qua proxy `7514` → **HTTP 200**.
  - Kiosk Web (`http://127.0.0.1:5173/`): **HTTP 200**.
  - Mock Payment Web HTTP (`http://127.0.0.1:3001/`): **HTTP 200**.
- **API Gateway, RBAC & Tenant Isolation (`http://127.0.0.1:8080`)**:
  - `GET /actuator/health` → `200` (`UP`), `GET /api/auth/health` → `200`.
  - `GET /api/v1/orders` (không token) → `401`.
  - `GET /api/platform/users` với token `scent.ops` (`OPERATIONS_MANAGER`) → `403` (RBAC).
  - `GET /api/reporting/dashboard?tenantId=9102&period=day` với token `brand.admin` (tenant `1`) → `403` (Tenant Isolation).
  - `GET /api/machines` → `200`, `GET /api/v1/orders` → `200`, `GET /api/reporting/dashboard?tenantId=1&period=day` → `200`, `GET /api/notifications` → `200`.
- **MQTT Broker ([test-broker.ps1](../../infra/mosquitto/test-broker.ps1))**: **6/6 PASS** (QoS 1 command/response, chặn xuyên máy, từ chối sai mật khẩu và retained message).

## 4. Trạng thái tích hợp

- **Chưa tự động migration** trên `scentstation-local-identity-db-1` (giữ nguyên database/volumes theo quy định).
- Việc triển khai `identity-service` từ `cleanup/phung-identity-platform` lên stack BE-FE đang chạy chỉ cần giữ `ddl-auto: update` (đã kiểm chứng trên bản sao cô lập) hoặc được nhóm duyệt chạy `ALTER TABLE users ADD COLUMN pending_approval BIT(1) NOT NULL DEFAULT 0;` trước khi `docker compose up -d --build identity-service api-gateway`.

# Báo cáo refactor TV1

## Baseline

Checkout E:/XD/NV1/ScentStation-TV1-Standard sạch tại commit 2b95c96 trên branch feature/phung-identity-platform-clean. Branch backup/phung-before-refactor-20261207 trỏ cùng commit. So với origin/main cục bộ tại b032e4b, branch đích thiếu 33 commit và có 6 commit riêng.

Maven 3.9.9 và Java 21.0.7 chạy trên Docker Desktop 28.5.1. Lần chạy Maven offline thiếu maven-surefire-common 3.2.5 và spring-cloud-dependencies 2023.0.3.

Baseline online đạt 90 test Java và skip 4 test Redis. Maven verify cuối báo BUILD SUCCESS ở cả hai module. Tổng lượt cuối gồm 94 Java và 4 JavaScript đạt, 0 lỗi, 4 skip. Ma trận có 8 PASS, 7 FAIL, 18 BLOCKED.

## Phase 2

Giữ nguyên HEAD và sáu commit ngày 06/12/2026. Không có cherry-pick, stage, commit hoặc push. Role nghiệp vụ còn sáu. Các cột legacy được giữ để rollback và tương thích dữ liệu; quyền nghiệp vụ đọc từ collection. Trạng thái có thêm UNASSIGNED; account chờ duyệt, bị khóa, vô hiệu hóa hoặc không có role hiệu lực không nhận grant nghiệp vụ trong principal.

Gateway đọc lại biến CORS_ALLOWED_ORIGIN_5, kể cả giá trị custom. Redis test chạy trên network cô lập với TV1_TEST_REDIS_HOST, còn MySQL fixture sử dụng TV1_TEST_MYSQL_URL và credential sinh riêng cho lần chạy. Container Maven gắn checkout chỉ đọc. Docker báo cạn subnet khi tạo thêm network, nên lượt sau dùng lại network test của Phase 2 đã có.

Clean verify cuối đạt 101/101 test Java, không skip. Ma trận Phase 2 có 13 PASS, 3 FAIL và 17 BLOCKED. Kiểm tra MySQL sau restart giữ 9 account và 9 assignment.

## Phạm vi và hợp đồng (Phase 1)

Các thay đổi mã nằm trong services/identity-service và services/api-gateway. AuthResponse giữ token, tokenType, userId, username và role. Response bổ sung roles, status và tenantId. Tài khoản chờ duyệt nhận roles rỗng trong AuthResponse và vẫn đọc được role tương thích cũ. AccountResponse bổ sung status với độ ưu tiên LOCKED, DISABLED, PENDING_APPROVAL rồi ACTIVE. Ba trường lưu trữ cũ vẫn được dùng. Đổi tenant qua User.setTenantId tăng tokenVersion, và các getter phạm vi trả bản sao bất biến.

Gateway giữ các route /api/admin/**, /api/staff/** và /api/customer/** vì còn quy tắc servlet và probe tương thích. GATEWAY_CONNECT_TIMEOUT_MS mặc định 2000 và GATEWAY_RESPONSE_TIMEOUT mặc định 30s. Phase 1 bỏ mục CORS_ALLOWED_ORIGIN_5. Phase 2 đã khôi phục biến này. Prometheus còn scrape /actuator/prometheus. Việc bảo vệ endpoint phải được kiểm tra cùng cấu hình scrape.

## Vòng đời tài khoản và JWT

Identity đăng ký customer ở trạng thái active. Luồng staff có thể yêu cầu duyệt, được cấp quyền khi duyệt hoặc bị từ chối. JWT lưu userId, username và tokenVersion, kèm role/roles/tenantId cho tương thích. Identity xác minh chữ ký và expiry, đọc lại account và kiểm tra version, trạng thái và tenant trước khi tạo principal từ database. Logout, thay đổi role, thông tin đăng nhập, tenant và phạm vi làm phiên cũ mất hiệu lực. Dịch vụ gọi introspection với Bearer và INTERNAL_SERVICE_KEY. Gateway sử dụng kết quả introspection cho rate limiting và chuyển tiếp Bearer để downstream thực thi chính sách của mình.

## Chạy lại trên PowerShell

Lệnh sau dùng volume Maven riêng, checkout chỉ đọc và không kết nối database dự án. Cần Maven Central nếu volume chưa có dependency.

```powershell
Set-Location -LiteralPath 'E:/XD/NV1/ScentStation-TV1-Standard'
git status --short --branch
git diff --check
$checkout = (Get-Location).Path
docker run --pull=never --rm --mount "type=bind,source=$checkout,target=/source,readonly" --mount "type=volume,source=scentstation-tv1-strict-20261207-maven,target=/root/.m2" maven:3.9.9-eclipse-temurin-21 sh -c 'mkdir -p /tmp/verify && cp -a /source/services/identity-service /source/services/api-gateway /tmp/verify/ && cd /tmp/verify/identity-service && mvn -B -ntp verify && cd /tmp/verify/api-gateway && mvn -B -ntp verify'
node --test --test-isolation=none services/api-gateway/src/test/js/metrics.test.cjs
```

## Kết quả phạm vi

Chi tiết theo từng yêu cầu ở [ma trận 33 mục](STRICT-33-REQUIREMENTS.md), [kiểm chứng package](PACKAGE-STRUCTURE-VERIFICATION.md), [migration](DATABASE-MIGRATION-VERIFICATION.md) và [kết quả test](SECURITY-TEST-REPORT.md). Phiên làm việc giữ HEAD và origin/main cục bộ tại các commit ghi ở baseline. Các file nằm trong working tree, chưa stage, commit, push hoặc merge. Không dùng database, volume dữ liệu hoặc container cũ để chạy test.

## Danh sách file

Các di chuyển được ghép theo tên file duy nhất trong từng module. Git hiển thị cặp xóa và untracked khi chưa stage.

| Loại | File |
|---|---|
| Move | `services/api-gateway/src/main/java/com/scentstation/gateway/GatewayRateLimitFilter.java` → `services/api-gateway/src/main/java/com/scentstation/gateway/filter/GatewayRateLimitFilter.java` |
| Move | `services/api-gateway/src/main/java/com/scentstation/gateway/GatewayRateLimitStore.java` → `services/api-gateway/src/main/java/com/scentstation/gateway/store/GatewayRateLimitStore.java` |
| Move | `services/api-gateway/src/main/java/com/scentstation/gateway/GatewayTrustBoundaryFilter.java` → `services/api-gateway/src/main/java/com/scentstation/gateway/filter/GatewayTrustBoundaryFilter.java` |
| Move | `services/api-gateway/src/main/java/com/scentstation/gateway/RateLimitIdentityResolver.java` → `services/api-gateway/src/main/java/com/scentstation/gateway/security/RateLimitIdentityResolver.java` |
| Move | `services/api-gateway/src/main/java/com/scentstation/gateway/RateLimitIdentityUnavailableException.java` → `services/api-gateway/src/main/java/com/scentstation/gateway/exception/RateLimitIdentityUnavailableException.java` |
| Move | `services/api-gateway/src/main/java/com/scentstation/gateway/RedisGatewayRateLimitStore.java` → `services/api-gateway/src/main/java/com/scentstation/gateway/store/RedisGatewayRateLimitStore.java` |
| Move | `services/api-gateway/src/main/java/com/scentstation/gateway/TrustedRateLimitIdentityResolver.java` → `services/api-gateway/src/main/java/com/scentstation/gateway/security/TrustedRateLimitIdentityResolver.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/account/AccountAdminService.java` → `services/identity-service/src/main/java/com/scentstation/identity/service/AccountAdminService.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/account/AccountRequests.java` → `services/identity-service/src/main/java/com/scentstation/identity/dto/request/AccountRequests.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/account/AccountResponse.java` → `services/identity-service/src/main/java/com/scentstation/identity/dto/response/AccountResponse.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/account/AccountSearch.java` → `services/identity-service/src/main/java/com/scentstation/identity/service/AccountSearch.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/account/AdminUserController.java` → `services/identity-service/src/main/java/com/scentstation/identity/controller/AdminUserController.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/audit/AuditController.java` → `services/identity-service/src/main/java/com/scentstation/identity/controller/AuditController.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/audit/AuditEvent.java` → `services/identity-service/src/main/java/com/scentstation/identity/entity/AuditEvent.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/audit/AuditRepository.java` → `services/identity-service/src/main/java/com/scentstation/identity/repository/AuditRepository.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/audit/AuditSearch.java` → `services/identity-service/src/main/java/com/scentstation/identity/service/AuditSearch.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/audit/AuditService.java` → `services/identity-service/src/main/java/com/scentstation/identity/service/AuditService.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/config/JwtAuthenticationFilter.java` → `services/identity-service/src/main/java/com/scentstation/identity/security/jwt/JwtAuthenticationFilter.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/config/PendingApprovalSchemaMigration.java` → `services/identity-service/src/main/java/com/scentstation/identity/migration/PendingApprovalSchemaMigration.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/config/PlatformAdminBootstrap.java` → `services/identity-service/src/main/java/com/scentstation/identity/migration/PlatformAdminBootstrap.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/console/AuditCsvExporter.java` → `services/identity-service/src/main/java/com/scentstation/identity/util/AuditCsvExporter.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/console/ConsoleOverviewService.java` → `services/identity-service/src/main/java/com/scentstation/identity/service/ConsoleOverviewService.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/console/PlatformConsoleController.java` → `services/identity-service/src/main/java/com/scentstation/identity/controller/PlatformConsoleController.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/dto/AuthResponse.java` → `services/identity-service/src/main/java/com/scentstation/identity/dto/response/AuthResponse.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/dto/ChangePasswordRequest.java` → `services/identity-service/src/main/java/com/scentstation/identity/dto/request/ChangePasswordRequest.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/dto/ChangeUsernameRequest.java` → `services/identity-service/src/main/java/com/scentstation/identity/dto/request/ChangeUsernameRequest.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/dto/LoginRequest.java` → `services/identity-service/src/main/java/com/scentstation/identity/dto/request/LoginRequest.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/dto/PublicTenantSummary.java` → `services/identity-service/src/main/java/com/scentstation/identity/dto/response/PublicTenantSummary.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/dto/RegisterRequest.java` → `services/identity-service/src/main/java/com/scentstation/identity/dto/request/RegisterRequest.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/dto/SearchPage.java` → `services/identity-service/src/main/java/com/scentstation/identity/dto/response/SearchPage.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/dto/StaffRegisterRequest.java` → `services/identity-service/src/main/java/com/scentstation/identity/dto/request/StaffRegisterRequest.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/dto/StaffRegisterResponse.java` → `services/identity-service/src/main/java/com/scentstation/identity/dto/response/StaffRegisterResponse.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/dto/StaffRoleRequest.java` → `services/identity-service/src/main/java/com/scentstation/identity/dto/request/StaffRoleRequest.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/rbac/AccessPolicy.java` → `services/identity-service/src/main/java/com/scentstation/identity/security/rbac/AccessPolicy.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/rbac/AccountPrincipal.java` → `services/identity-service/src/main/java/com/scentstation/identity/security/rbac/AccountPrincipal.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/rbac/Permission.java` → `services/identity-service/src/main/java/com/scentstation/identity/security/rbac/Permission.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/rbac/RolePermissions.java` → `services/identity-service/src/main/java/com/scentstation/identity/security/rbac/RolePermissions.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/service/JwtService.java` → `services/identity-service/src/main/java/com/scentstation/identity/security/jwt/JwtService.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/service/LoginAttemptSecurity.java` → `services/identity-service/src/main/java/com/scentstation/identity/security/LoginAttemptSecurity.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/tenant/CreateTenantRequest.java` → `services/identity-service/src/main/java/com/scentstation/identity/dto/request/CreateTenantRequest.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/tenant/RedisTenantProfileCache.java` → `services/identity-service/src/main/java/com/scentstation/identity/cache/RedisTenantProfileCache.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/tenant/Tenant.java` → `services/identity-service/src/main/java/com/scentstation/identity/entity/Tenant.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/tenant/TenantController.java` → `services/identity-service/src/main/java/com/scentstation/identity/controller/TenantController.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/tenant/TenantProfile.java` → `services/identity-service/src/main/java/com/scentstation/identity/dto/request/TenantProfile.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/tenant/TenantProfileCache.java` → `services/identity-service/src/main/java/com/scentstation/identity/cache/TenantProfileCache.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/tenant/TenantProfileSnapshot.java` → `services/identity-service/src/main/java/com/scentstation/identity/cache/TenantProfileSnapshot.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/tenant/TenantRepository.java` → `services/identity-service/src/main/java/com/scentstation/identity/repository/TenantRepository.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/tenant/TenantService.java` → `services/identity-service/src/main/java/com/scentstation/identity/service/TenantService.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/tenant/TenantView.java` → `services/identity-service/src/main/java/com/scentstation/identity/dto/response/TenantView.java` |
| Move | `services/identity-service/src/main/java/com/scentstation/identity/tenant/UpdateTenantRequest.java` → `services/identity-service/src/main/java/com/scentstation/identity/dto/request/UpdateTenantRequest.java` |
| Move | `services/identity-service/src/test/java/com/scentstation/identity/account/AccountAdminServiceTest.java` → `services/identity-service/src/test/java/com/scentstation/identity/service/AccountAdminServiceTest.java` |
| Move | `services/identity-service/src/test/java/com/scentstation/identity/config/PendingApprovalSchemaMigrationTest.java` → `services/identity-service/src/test/java/com/scentstation/identity/migration/PendingApprovalSchemaMigrationTest.java` |
| Move | `services/identity-service/src/test/java/com/scentstation/identity/console/AuditCsvExporterTest.java` → `services/identity-service/src/test/java/com/scentstation/identity/util/AuditCsvExporterTest.java` |
| Move | `services/identity-service/src/test/java/com/scentstation/identity/rbac/AccessPolicyTest.java` → `services/identity-service/src/test/java/com/scentstation/identity/security/rbac/AccessPolicyTest.java` |
| Move | `services/identity-service/src/test/java/com/scentstation/identity/rbac/RolePermissionsTest.java` → `services/identity-service/src/test/java/com/scentstation/identity/security/rbac/RolePermissionsTest.java` |
| Move | `services/identity-service/src/test/java/com/scentstation/identity/rbac/TokenVersionTest.java` → `services/identity-service/src/test/java/com/scentstation/identity/security/rbac/TokenVersionTest.java` |
| Move | `services/identity-service/src/test/java/com/scentstation/identity/service/JwtServiceSecurityTest.java` → `services/identity-service/src/test/java/com/scentstation/identity/security/jwt/JwtServiceSecurityTest.java` |
| Move | `services/identity-service/src/test/java/com/scentstation/identity/service/LoginAttemptSecurityTest.java` → `services/identity-service/src/test/java/com/scentstation/identity/security/LoginAttemptSecurityTest.java` |
| Move | `services/identity-service/src/test/java/com/scentstation/identity/tenant/RedisTenantProfileCacheIntegrationTest.java` → `services/identity-service/src/test/java/com/scentstation/identity/cache/RedisTenantProfileCacheIntegrationTest.java` |
| Move | `services/identity-service/src/test/java/com/scentstation/identity/tenant/TenantProfileInvalidationTest.java` → `services/identity-service/src/test/java/com/scentstation/identity/service/TenantProfileInvalidationTest.java` |
| Move | `services/identity-service/src/test/java/com/scentstation/identity/tenant/TenantProfileRedisUnavailableTest.java` → `services/identity-service/src/test/java/com/scentstation/identity/service/TenantProfileRedisUnavailableTest.java` |
| Move | `services/identity-service/src/test/java/com/scentstation/identity/tenant/TenantViewLiveStatusTest.java` → `services/identity-service/src/test/java/com/scentstation/identity/service/TenantViewLiveStatusTest.java` |
| Modify | `services/api-gateway/src/main/resources/application.yml` |
| Modify | `services/api-gateway/src/test/java/com/scentstation/gateway/GatewayRateLimitFilterTest.java` |
| Modify | `services/api-gateway/src/test/java/com/scentstation/gateway/GatewayTrustBoundaryFilterTest.java` |
| Modify | `services/api-gateway/src/test/java/com/scentstation/gateway/RedisGatewayRateLimitIntegrationTest.java` |
| Modify | `services/api-gateway/src/test/java/com/scentstation/gateway/TrustedRateLimitIdentityResolverTest.java` |
| Modify | `services/identity-service/src/main/java/com/scentstation/identity/config/SecurityConfig.java` |
| Modify | `services/identity-service/src/main/java/com/scentstation/identity/controller/AuthController.java` |
| Modify | `services/identity-service/src/main/java/com/scentstation/identity/controller/InternalIntrospectionController.java` |
| Modify | `services/identity-service/src/main/java/com/scentstation/identity/controller/InternalNotificationAuthorizationController.java` |
| Modify | `services/identity-service/src/main/java/com/scentstation/identity/entity/User.java` |
| Modify | `services/identity-service/src/main/java/com/scentstation/identity/service/AuthService.java` |
| Modify | `services/identity-service/src/test/java/com/scentstation/identity/config/IdentityPhaseTwoIntegrationTest.java` |
| Modify | `services/identity-service/src/test/java/com/scentstation/identity/config/SecurityAuthorizationTest.java` |
| Modify | `services/identity-service/src/test/java/com/scentstation/identity/console/PlatformConsoleSecurityTest.java` |
| Modify | `services/identity-service/src/test/java/com/scentstation/identity/controller/InternalIntrospectionControllerTest.java` |
| Modify | `services/identity-service/src/test/java/com/scentstation/identity/controller/InternalIntrospectionSecurityTest.java` |
| Modify | `services/identity-service/src/test/java/com/scentstation/identity/controller/InternalNotificationAuthorizationControllerTest.java` |
| Modify | `services/identity-service/src/test/java/com/scentstation/identity/service/AuthServiceTest.java` |
| Add | `docs/identity-platform/DATABASE-MIGRATION-VERIFICATION.md` |
| Add | `docs/identity-platform/FINAL-REFACTOR-REPORT.md` |
| Add | `docs/identity-platform/PACKAGE-STRUCTURE-VERIFICATION.md` |
| Add | `docs/identity-platform/SECURITY-TEST-REPORT.md` |
| Add | `docs/identity-platform/STRICT-33-REQUIREMENTS.md` |
| Add | `services/identity-service/src/main/java/com/scentstation/identity/entity/AccountStatus.java` |

## Chạy kiểm thử với Redis và MySQL thật

Dùng Redis và MySQL mới trên Docker network test riêng. Maven test runner tham gia cùng network và mount checkout ở chế độ chỉ đọc. Không mount Docker socket. Đặt `TV1_TEST_REDIS_HOST` bằng network alias của Redis và `TV1_TEST_REDIS_PORT` nếu dùng cổng khác 6379. MySQL fixture yêu cầu schema trống tên `tv1_role_fixture`. Truyền `TV1_TEST_MYSQL_URL`, `TV1_TEST_MYSQL_USER` và `TV1_TEST_MYSQL_PASSWORD` từ cấu hình container test. Chạy tuần tự `mvn -B clean verify` tại Identity rồi Gateway. Restart chỉ container MySQL test và đối chiếu `SHOW CREATE TABLE users`, `SHOW CREATE TABLE user_roles` cùng số bản ghi.

## File Phase 2

Các thay đổi chính trong checkout so với Phase 1 gồm `Role.java`, `User.java`, `AccountStatus.java`, `RolePermissions.java`, `AccountPrincipal.java`, `JwtService.java`, `AccountSearch.java`, `AccountAdminService.java`, `AuthService.java`, `AccountResponse.java`, `RoleCollectionMigration.java`, `RoleCollectionMigrationIntegrationTest.java` và các test Identity đồng bộ theo hợp đồng sáu role. Gateway cập nhật `application.yml`, `ApiGatewayApplicationTest.java` và `RedisGatewayRateLimitIntegrationTest.java`. Identity cũng cập nhật `RedisTenantProfileCacheIntegrationTest.java`.

Đã xác minh nâng cấp từ schema do 2b95c96 tạo. STAFF cũ đăng nhập 200 và không có role hiệu lực. Tổng test tự động Phase 2 là 215 PASS, 2 FAIL trong Admin Web và Machine ở các module ngoài phạm vi, 0 SKIPPED. Hai smoke HTTP chạy độc lập với các suite tự động.

## Phase 3 · vận hành tài liệu và giám sát

Đặt `TV1_DOCS_USERNAME` và `TV1_DOCS_PASSWORD_HASH` cho cả Gateway lẫn Identity để truy cập Swagger UI bằng cùng tài khoản tài liệu. Giá trị mật khẩu là hash BCrypt, ví dụ lấy từ hệ thống quản lý secret và giữ nguyên ký tự dollar khi cấu hình `.env`. Gateway phục vụ UI tại `/swagger-ui.html` và lấy spec Identity qua `/openapi/identity`. Thiết lập HTTPS khi truy cập tài liệu qua mạng không tin cậy.

Prometheus scrape TV1 bằng token bootstrap dẫn xuất có phạm vi chỉ đọc metrics từ `INTERNAL_SERVICE_KEY`. Volume `tv1-prometheus-secrets` chỉ chứa token scrape. Job TV1 relabel thành `scentstation-services` để giữ truy vấn Grafana và alert hiện tại. Health vẫn dùng endpoint như cũ. Platform Console gửi JWT của Platform Super Admin khi lấy metrics.

Hai lỗi downstream đã được tái hiện trên bản trích xuất của 2b95c96. Các module Admin Web và Machine giữ nguyên trong working tree.

Phase 3 cập nhật ma trận lên 18 PASS, 0 FAIL, 15 BLOCKED. Clean verify TV1 đạt 104/104 với 0 skip. Khi smoke, Swagger UI hai service trả 200 với credential, metrics 401 khi thiếu credential, Prometheus thấy đủ hai target TV1 UP, và account STAFF cũ bị từ chối ở ba API nghiệp vụ.

Lượt Swagger và migration ghi nhận 21 PASS, 0 FAIL, 12 BLOCKED trong ma trận TV1. Hai lỗi regression ngoài TV1 vẫn tái hiện trên baseline. Cả ADMIN và STAFF cũ giữ account sau nâng cấp. Reporting đã chạy test xác thực với Identity thật. Restart MySQL test xác nhận 6 account, 5 bản ghi role và 2 audit đăng ký giữ nguyên.

## Kết quả Phase 3 cuối

Ma trận có **25 PASS, 0 FAIL, 8 BLOCKED**. Tám mục còn thiếu bằng chứng là G01, G08, G12, I07, I15, I16, I18 và I20. Phần regression có hai lỗi tái hiện độc lập trên baseline ở Admin Web và Machine, cùng 33 test downstream tự skip theo điều kiện có sẵn. Phạm vi test còn thiếu bao gồm workflow ứng dụng Kafka/MQTT đầy đủ và hiệu năng nạp collection Identity. Cả hai suite của TV1 chạy 104/104, không skip.

HEAD giữ ở 2b95c96, 12 commit đầu nhánh vẫn nguyên thứ tự. Sáu commit ngày 06/12/2026 cùng các ghi chú tiếng Việt tương ứng được giữ. Các thay đổi mã ngoài hai module TV1 chỉ gồm cấu hình triển khai scrape Prometheus. Không có file staged và git diff --check đạt.

## Phase 4 · xác minh nghiêm ngặt

Trước khi Docker phục hồi, ma trận hiện **29/33 PASS, 0 FAIL, 4 BLOCKED**. Các mục chưa đủ bằng chứng là **G01, G08, I07, I20**. DDL nguyên văn của bảy bảng chưa trích xuất được sau khi daemon ngừng phản hồi. Giữ kết quả metadata MySQL thật, đo Hibernate và các regression hiện có. Hai lỗi nhóm Admin Web/Machine có nguồn, mức độ và đề xuất sửa trong báo cáo bảo mật. Sáu backend được build từ đúng working tree trong fixture cô lập nhưng lượt smoke đầu không qua Gateway startup. Sửa cho Gateway hoạt động khi Swagger chưa cấu hình credential và xác minh 23 test Gateway trên bản sao tạm. Docker restart được người dùng cho phép, lệnh chính thức trả `Failed to stop Docker Desktop ... context deadline exceeded`. Hai endpoint `desktop-linux`/`default` cùng timeout 12 giây. Không đánh dấu PASS các luồng chưa chạy.

Sau khi được phép, đã chạy `wsl.exe --terminate docker-desktop`, xác nhận distro đã dừng, khởi động lại các tiến trình Docker Desktop và thử kết nối Engine sáu lần. Engine vẫn không phản hồi. Lượt `clean verify` đầy đủ với fixture mới và smoke sáu backend chưa khởi chạy.

## Nghiệm thu sau khi Docker Engine phục hồi

Đã chạy tuần tự `mvn -B -o clean verify` trong Maven JDK 21 với MySQL 8.4 và Redis 7.4 thật. Identity **90/90**, Gateway **24/24**, tổng **114/114**, không có lỗi hoặc skip. Lượt này có RoleCollectionMigration, Hibernate query count và Redis integration cho cả Identity lẫn Gateway. Kết quả HTTP và trạng thái từng yêu cầu nằm trong ma trận và báo cáo bảo mật.

Đã xuất đủ bảy `SHOW CREATE TABLE` từ schema nghiệm thu và xác minh bốn FK về `users.id`. ERD, Class Diagram và hai vòng đời được cập nhật. Đã đối chiếu toàn bộ 69 class Java chính với đường dẫn package và xác nhận 12 commit lịch sử tại HEAD `2b95c96`.

Trên lượt nghiệm thu, cả sáu backend đạt bốn tình huống JWT. Kết quả Introspection là 2 cho Catalog, Machine, Order, Operation và 1 cho Reporting, Notification, cộng một lượt xác thực qua endpoint riêng ở hai service sau. Kiểm tra đối chứng gọi thẳng xác nhận số lượt phía downstream. Lượt độc lập MQTT `DEVICE_ALERT` → Machine → Kafka → Notification lưu một bản ghi.

**Kết quả nghiệm thu cuối 32/33 PASS, 0 FAIL, 1 BLOCKED.** I07 vẫn bị chặn bởi Machine Service ở baseline. Kỹ thuật viên chưa có phân công máy nhận `200` thay vì `403`. I20 đi qua các API ứng dụng Kiosk và Mock Payment trên fixture cô lập, đạt `DISPENSED`, Kafka `SUCCESS` và tồn kho giảm đúng một lần. Kết quả này kiểm chứng API và liên service. Giao diện có bộ test riêng. Phần telemetry của simulator và lỗi mặc định origin Mock Payment được ghi riêng trong báo cáo bảo mật.

## Kiểm toán bàn giao cuối

Kết quả giữ **32/33 PASS, 0 FAIL, 1 BLOCKED**. Xác nhận 12 commit trên `feature/phung-identity-platform-clean` tại `2b95c96` và đối chiếu đủ 62 đường dẫn Java cũ với đường dẫn đích trong working tree. Rà 69 file Java production theo trách nhiệm package và sáu lớp có ghi chú tiếng Việt. Audit này không sửa mã chức năng.

Compose chỉ thay đổi phần cấu hình của Identity, Gateway, Prometheus và initializer. Các service thành viên khác, network và giá trị khai báo volume cũ khớp baseline. Prometheus có thêm volume riêng và phụ thuộc vào kết quả initializer. Sáu scrape target thành viên khác giữ nguyên và hai target TV1 giữ nhãn job hiện có sau relabel. Cú pháp và initializer cô lập đều đạt. Hai lỗi I07 và MACHINE_CONFIGURE của Admin Web nằm ngoài phạm vi sửa của TV1.

- ERD Identity [PNG HD](diagrams/IDENTITY-ERD.png) và [Draw.io](diagrams/IDENTITY-ERD.drawio).
- Class Diagram TV1 [PNG HD](diagrams/TV1-CLASS-DIAGRAM.png) và [Draw.io](diagrams/TV1-CLASS-DIAGRAM.drawio).
- [Hồ sơ chuyển nhóm Machine Service](I07-MACHINE-SERVICE-HANDOFF.md).

### Nội dung commit đề xuất

`refactor(tv1): hoàn thiện Identity, Gateway và hồ sơ nghiệm thu Phase 4`

Nội dung mô tả gồm chuyển package và giữ ghi chú thiết kế, kiểm chứng RBAC/migration và thu hồi JWT, bảo vệ Swagger/Actuator/Prometheus, bổ sung kiểm thử hồi quy và hồ sơ nghiệm thu với I07 BLOCKED. Danh sách bên dưới bao gồm đường dẫn nguồn cũ cần ghi nhận xóa và đường dẫn đích tương ứng. Loại trừ `.env`, secret volume, JWT runtime, log, build cache, `target` và phụ thuộc cài đặt local.

<details>
<summary>Danh s?ch ???ng d?n ?? xu?t commit</summary>

- `M` `services/identity-service/pom.xml`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/account/AccountAdminService.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/account/AccountRequests.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/account/AccountResponse.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/account/AccountSearch.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/account/AdminUserController.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/audit/AuditController.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/audit/AuditEvent.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/audit/AuditRepository.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/audit/AuditSearch.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/audit/AuditService.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/cache/RedisTenantProfileCache.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/cache/TenantProfileCache.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/cache/TenantProfileSnapshot.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/config/ApiDocsSecurityConfig.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/config/JwtAuthenticationFilter.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/config/PendingApprovalSchemaMigration.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/config/PlatformAdminBootstrap.java`
- `M` `services/identity-service/src/main/java/com/scentstation/identity/config/SecurityConfig.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/console/AuditCsvExporter.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/console/ConsoleOverviewService.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/console/PlatformConsoleController.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/controller/AdminUserController.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/controller/AuditController.java`
- `M` `services/identity-service/src/main/java/com/scentstation/identity/controller/AuthController.java`
- `M` `services/identity-service/src/main/java/com/scentstation/identity/controller/InternalIntrospectionController.java`
- `M` `services/identity-service/src/main/java/com/scentstation/identity/controller/InternalNotificationAuthorizationController.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/controller/PlatformConsoleController.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/controller/TenantController.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/dto/AuthResponse.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/dto/ChangePasswordRequest.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/dto/ChangeUsernameRequest.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/dto/LoginRequest.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/dto/PublicTenantSummary.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/dto/RegisterRequest.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/dto/SearchPage.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/dto/StaffRegisterRequest.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/dto/StaffRegisterResponse.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/dto/StaffRoleRequest.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/dto/request/AccountRequests.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/dto/request/ChangePasswordRequest.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/dto/request/ChangeUsernameRequest.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/dto/request/CreateTenantRequest.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/dto/request/LoginRequest.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/dto/request/RegisterRequest.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/dto/request/StaffRegisterRequest.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/dto/request/StaffRoleRequest.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/dto/request/TenantProfile.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/dto/request/UpdateTenantRequest.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/dto/response/AccountResponse.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/dto/response/AuthResponse.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/dto/response/PublicTenantSummary.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/dto/response/SearchPage.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/dto/response/StaffRegisterResponse.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/dto/response/TenantView.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/entity/AccountStatus.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/entity/AuditEvent.java`
- `M` `services/identity-service/src/main/java/com/scentstation/identity/entity/Role.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/entity/Tenant.java`
- `M` `services/identity-service/src/main/java/com/scentstation/identity/entity/User.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/migration/PendingApprovalSchemaMigration.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/migration/PlatformAdminBootstrap.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/migration/RoleCollectionMigration.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/rbac/AccessPolicy.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/rbac/AccountPrincipal.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/rbac/Permission.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/rbac/RolePermissions.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/repository/AuditRepository.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/repository/TenantRepository.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/security/LoginAttemptSecurity.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/security/PasswordInput.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/security/jwt/JwtAuthenticationFilter.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/security/jwt/JwtService.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/security/rbac/AccessPolicy.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/security/rbac/AccountPrincipal.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/security/rbac/Permission.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/security/rbac/RolePermissions.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/service/AccountAdminService.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/service/AccountSearch.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/service/AuditSearch.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/service/AuditService.java`
- `M` `services/identity-service/src/main/java/com/scentstation/identity/service/AuthService.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/service/ConsoleOverviewService.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/service/JwtService.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/service/LoginAttemptSecurity.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/service/TenantService.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/tenant/CreateTenantRequest.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/tenant/RedisTenantProfileCache.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/tenant/Tenant.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/tenant/TenantController.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/tenant/TenantProfile.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/tenant/TenantProfileCache.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/tenant/TenantProfileSnapshot.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/tenant/TenantRepository.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/tenant/TenantService.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/tenant/TenantView.java`
- `D` `services/identity-service/src/main/java/com/scentstation/identity/tenant/UpdateTenantRequest.java`
- `A` `services/identity-service/src/main/java/com/scentstation/identity/util/AuditCsvExporter.java`
- `M` `services/identity-service/src/main/resources/application.yml`
- `D` `services/identity-service/src/test/java/com/scentstation/identity/account/AccountAdminServiceTest.java`
- `A` `services/identity-service/src/test/java/com/scentstation/identity/cache/RedisTenantProfileCacheIntegrationTest.java`
- `M` `services/identity-service/src/test/java/com/scentstation/identity/config/IdentityPhaseTwoIntegrationTest.java`
- `D` `services/identity-service/src/test/java/com/scentstation/identity/config/PendingApprovalSchemaMigrationTest.java`
- `M` `services/identity-service/src/test/java/com/scentstation/identity/config/ProbeController.java`
- `M` `services/identity-service/src/test/java/com/scentstation/identity/config/SecurityAuthorizationTest.java`
- `D` `services/identity-service/src/test/java/com/scentstation/identity/console/AuditCsvExporterTest.java`
- `M` `services/identity-service/src/test/java/com/scentstation/identity/console/PlatformConsoleSecurityTest.java`
- `M` `services/identity-service/src/test/java/com/scentstation/identity/controller/InternalIntrospectionControllerTest.java`
- `M` `services/identity-service/src/test/java/com/scentstation/identity/controller/InternalIntrospectionSecurityTest.java`
- `M` `services/identity-service/src/test/java/com/scentstation/identity/controller/InternalNotificationAuthorizationControllerTest.java`
- `A` `services/identity-service/src/test/java/com/scentstation/identity/migration/PendingApprovalSchemaMigrationTest.java`
- `A` `services/identity-service/src/test/java/com/scentstation/identity/migration/RoleCollectionMigrationIntegrationTest.java`
- `D` `services/identity-service/src/test/java/com/scentstation/identity/rbac/AccessPolicyTest.java`
- `D` `services/identity-service/src/test/java/com/scentstation/identity/rbac/RolePermissionsTest.java`
- `D` `services/identity-service/src/test/java/com/scentstation/identity/rbac/TokenVersionTest.java`
- `A` `services/identity-service/src/test/java/com/scentstation/identity/repository/UserQueryCountIntegrationTest.java`
- `A` `services/identity-service/src/test/java/com/scentstation/identity/security/LoginAttemptSecurityTest.java`
- `A` `services/identity-service/src/test/java/com/scentstation/identity/security/PasswordInputTest.java`
- `A` `services/identity-service/src/test/java/com/scentstation/identity/security/jwt/JwtServiceSecurityTest.java`
- `A` `services/identity-service/src/test/java/com/scentstation/identity/security/rbac/AccessPolicyTest.java`
- `A` `services/identity-service/src/test/java/com/scentstation/identity/security/rbac/RolePermissionsTest.java`
- `A` `services/identity-service/src/test/java/com/scentstation/identity/security/rbac/TokenVersionTest.java`
- `A` `services/identity-service/src/test/java/com/scentstation/identity/service/AccountAdminServiceTest.java`
- `M` `services/identity-service/src/test/java/com/scentstation/identity/service/AuthServiceTest.java`
- `D` `services/identity-service/src/test/java/com/scentstation/identity/service/JwtServiceSecurityTest.java`
- `D` `services/identity-service/src/test/java/com/scentstation/identity/service/LoginAttemptSecurityTest.java`
- `A` `services/identity-service/src/test/java/com/scentstation/identity/service/TenantProfileInvalidationTest.java`
- `A` `services/identity-service/src/test/java/com/scentstation/identity/service/TenantProfileRedisUnavailableTest.java`
- `A` `services/identity-service/src/test/java/com/scentstation/identity/service/TenantViewLiveStatusTest.java`
- `D` `services/identity-service/src/test/java/com/scentstation/identity/tenant/RedisTenantProfileCacheIntegrationTest.java`
- `D` `services/identity-service/src/test/java/com/scentstation/identity/tenant/TenantProfileInvalidationTest.java`
- `D` `services/identity-service/src/test/java/com/scentstation/identity/tenant/TenantProfileRedisUnavailableTest.java`
- `D` `services/identity-service/src/test/java/com/scentstation/identity/tenant/TenantViewLiveStatusTest.java`
- `A` `services/identity-service/src/test/java/com/scentstation/identity/util/AuditCsvExporterTest.java`
- `M` `services/api-gateway/pom.xml`
- `D` `services/api-gateway/src/main/java/com/scentstation/gateway/GatewayRateLimitFilter.java`
- `D` `services/api-gateway/src/main/java/com/scentstation/gateway/GatewayRateLimitStore.java`
- `D` `services/api-gateway/src/main/java/com/scentstation/gateway/GatewayTrustBoundaryFilter.java`
- `D` `services/api-gateway/src/main/java/com/scentstation/gateway/RateLimitIdentityResolver.java`
- `D` `services/api-gateway/src/main/java/com/scentstation/gateway/RateLimitIdentityUnavailableException.java`
- `D` `services/api-gateway/src/main/java/com/scentstation/gateway/RedisGatewayRateLimitStore.java`
- `D` `services/api-gateway/src/main/java/com/scentstation/gateway/TrustedRateLimitIdentityResolver.java`
- `A` `services/api-gateway/src/main/java/com/scentstation/gateway/config/ApiDocsSecurityConfig.java`
- `A` `services/api-gateway/src/main/java/com/scentstation/gateway/config/ManagementSecurityConfig.java`
- `A` `services/api-gateway/src/main/java/com/scentstation/gateway/exception/GatewayErrorAttributes.java`
- `A` `services/api-gateway/src/main/java/com/scentstation/gateway/exception/GatewayErrorResponse.java`
- `A` `services/api-gateway/src/main/java/com/scentstation/gateway/exception/RateLimitIdentityUnavailableException.java`
- `A` `services/api-gateway/src/main/java/com/scentstation/gateway/filter/GatewayRateLimitFilter.java`
- `A` `services/api-gateway/src/main/java/com/scentstation/gateway/filter/GatewayTrustBoundaryFilter.java`
- `A` `services/api-gateway/src/main/java/com/scentstation/gateway/security/RateLimitIdentityResolver.java`
- `A` `services/api-gateway/src/main/java/com/scentstation/gateway/security/TrustedRateLimitIdentityResolver.java`
- `A` `services/api-gateway/src/main/java/com/scentstation/gateway/store/GatewayRateLimitStore.java`
- `A` `services/api-gateway/src/main/java/com/scentstation/gateway/store/RedisGatewayRateLimitStore.java`
- `M` `services/api-gateway/src/main/resources/application.yml`
- `M` `services/api-gateway/src/main/resources/static/tv1-console/console.js`
- `M` `services/api-gateway/src/test/java/com/scentstation/gateway/ApiGatewayApplicationTest.java`
- `M` `services/api-gateway/src/test/java/com/scentstation/gateway/GatewayRateLimitFilterTest.java`
- `M` `services/api-gateway/src/test/java/com/scentstation/gateway/GatewayTrustBoundaryFilterTest.java`
- `M` `services/api-gateway/src/test/java/com/scentstation/gateway/RedisGatewayRateLimitIntegrationTest.java`
- `M` `services/api-gateway/src/test/java/com/scentstation/gateway/TrustedRateLimitIdentityResolverTest.java`
- `M` `docker-compose.yml`
- `M` `monitoring/prometheus/prometheus.yml`
- `A` `docs/identity-platform/DATABASE-MIGRATION-VERIFICATION.md`
- `A` `docs/identity-platform/FINAL-REFACTOR-REPORT.md`
- `A` `docs/identity-platform/I07-MACHINE-SERVICE-HANDOFF.md`
- `A` `docs/identity-platform/PACKAGE-STRUCTURE-VERIFICATION.md`
- `A` `docs/identity-platform/SECURITY-TEST-REPORT.md`
- `A` `docs/identity-platform/STRICT-33-REQUIREMENTS.md`
- `A` `docs/identity-platform/diagrams/IDENTITY-ERD.drawio`
- `A` `docs/identity-platform/diagrams/IDENTITY-ERD.png`
- `A` `docs/identity-platform/diagrams/TV1-CLASS-DIAGRAM.drawio`
- `A` `docs/identity-platform/diagrams/TV1-CLASS-DIAGRAM.png`

</details>

# Ma trận kiểm chứng TV1

PASS có bằng chứng thực thi áp dụng cho mục được nêu. FAIL có phần chức năng còn thiếu trong checkout hiện tại. BLOCKED chưa đủ bằng chứng để kết luận toàn mục. Báo cáo test ghi giới hạn của unit test và mock.

| Mã | Trạng thái | File và method | Thay đổi, bằng chứng và việc còn lại |
|---|---|---|---|
| G01 | PASS | Sáu API protected qua Gateway trên backend thật | Catalog, Machine, Order, Operation, Reporting và Notification cùng cho kết quả hợp lệ 200, thiếu token 401, hết hạn 401, logout 204 và tái dùng JWT đã thu hồi 401. Order dùng origin Mock Payment hợp lệ trong fixture. |
| G02 | PASS | `security/TrustedRateLimitIdentityResolver.resolve`, `controller/InternalIntrospectionController.introspect` | Giữ cấu hình INTERNAL_SERVICE_KEY khi chuyển package. `TrustedRateLimitIdentityResolverTest` và `InternalIntrospectionSecurityTest` đạt, gồm key thiếu và sai. |
| G03 | PASS | Gateway `application.yml`, `ApiGatewayApplicationTest.identityRouteUsesConfiguredUriAndApiPaths` | Giữ ba route tương thích do servlet security và các probe hiện có tham chiếu. Kiểm tra route Gateway và `SecurityAuthorizationTest` đạt. |
| G04 | PASS | `filter/GatewayTrustBoundaryFilter.filter` | Chuyển package. Hai test bộ lọc đạt với header giả và route nội bộ. |
| G05 | PASS | `GatewayRateLimitFilter.filter`, `RedisGatewayRateLimitStore.increment` | Test filter đạt với 429 và Redis unavailable. Test tích hợp Redis 7.4 đạt với INCR và TTL trên network riêng. |
| G06 | PASS | Gateway `application.yml`, `ApiGatewayApplicationTest.allowsConfiguredLegacyCorsOriginAndRejectsUnknownOrigin` | Khôi phục CORS_ALLOWED_ORIGIN_5. HTTP preflight chấp nhận origin cấu hình và từ chối origin lạ. |
| G07 | PASS | `gateway.config.ManagementSecurityConfig`, `identity.config.SecurityConfig`, `monitoring/prometheus/prometheus.yml` | Smoke hai service trả 401 khi scrape không có credential. Health 200. Prometheus query báo 2 target TV1 UP dưới job scentstation-services. |
| G08 | PASS | `TrustedRateLimitIdentityResolver.resolve`, metric HTTP của Identity | Gateway gọi một lần mỗi request có Bearer. Catalog, Machine, Order và Operation thêm một Introspection phía backend. Reporting và Notification dùng endpoint Identity riêng. Unit test xác nhận chia sẻ kết quả trong một exchange và kiểm tra lại ở request kế tiếp. |
| G09 | PASS | `spring.cloud.gateway.httpclient`, `ApiGatewayApplicationTest.returnsGatewayTimeoutForSlowUpstream` | Gateway trả 504 khi upstream vượt response timeout. Kết nối có timeout cấu hình 2000 ms. |
| G10 | PASS | `GatewayTrustBoundaryFilter.filter`, `TrustedRateLimitIdentityResolver.introspect`, `GlobalExceptionHandler.error` | HTTP Gateway → Identity trả 400 với requestId trong body trùng X-Request-Id phía Gateway và khác ID client gửi. Unit test xác nhận lượt introspection dùng ID Gateway. |
| G11 | PASS | `gateway.config.ApiDocsSecurityConfig`, `application.yml` | Swagger UI qua HTTP Basic tải 200. GET /openapi/identity trả spec Identity, có /api/auth/login và loại endpoint nội bộ. |
| G12 | PASS | `GatewayErrorAttributes.getErrorAttributes`, `GatewayRateLimitFilter.error`, `ApiDocsSecurityConfig.gatewayApiDocs` | Đối chiếu 11 file Java, các route và cấu hình. Chuẩn hóa code lỗi và requestId, giữ status và Retry-After. Gateway portable clean verify đạt 23 test có môi trường chạy được, gồm 504 có code/requestId và Swagger không credential. |
| G13 | PASS | `ApiGatewayApplicationTest`, `GatewayRateLimitFilterTest`, `GatewayTrustBoundaryFilterTest`, báo cáo Phase 3 | Tài liệu có hướng dẫn Swagger và scrape. Test lỗi Redis, 429, 504, origin lạ, header giả, auth Swagger/metrics và đường gọi Identity thực tế đã chạy. |
| I01 | PASS | `entity/Role`, `AccountPrincipal.from`, `AuthService.submitStaffRoleRequest` | Enum có sáu role. Test xác nhận account chưa có role không được quyền quản trị, pending không có grant, và MySQL giữ dữ liệu ADMIN/STAFF. |
| I02 | PASS | `User.getRoles`, `AccountSearch.within`, `RoleCollectionMigration.customize` | Runtime chỉ đọc user_roles để cấp quyền. Fixture đa vai trò giữ hai assignment và bỏ qua scalar BRAND_ADMIN mâu thuẫn. |
| I03 | PASS | `User.status`, `AccountStatus.from`, `AccountResponse.status` | HTTP trên MySQL thật xác nhận UNASSIGNED, PENDING_APPROVAL, ACTIVE, LOCKED, DISABLED. Hai trạng thái LOCKED/DISABLED từ chối login 401. |
| I04 | PASS | `RolePermissions.allowed`, `RolePermissionsTest.matrixHasExactlySixRolesAndThirtySevenPermissions` | Ma trận khớp sáu enum và 37 permission. Test ma trận và grant đạt. |
| I05 | PASS | `security/rbac/AccessPolicy.has`, `tenant`, `scope` | Chuyển package. Sáu test AccessPolicy đạt, gồm quyền và phạm vi. |
| I06 | PASS | `security/rbac/AccessPolicy.tenant`, `entity/User.setTenantId` | Thu hồi phiên khi đổi tenant. `AccessPolicyTest`, `TokenVersionTest` và test tenant bị đình chỉ đạt trong Identity. |
| I07 | BLOCKED | `AccessPolicyTest`, `MachineAuthorization.requireMachineScope`, `MachineSecurityIntegrationTest.technicianUnassignedMachineIsBlocked` | Qua Gateway và Machine thật, gán đúng máy 200, sai máy/location/tenant 403. Chưa được gán máy vẫn 200. Lỗi tái hiện trên baseline 2b95c96 và cần nhóm Machine sửa. |
| I08 | PASS | `JwtServiceSecurityTest`, `TokenVersionTest`, `InternalIntrospectionSecurityTest`, smoke HTTP | Kiểm chứng chữ ký, exp, version cũ và đổi quyền ở test JWT/RBAC. Đăng nhập, phát hành token, logout 204 và yêu cầu dùng lại token bị 401 trên MySQL thật. Reporting thực hiện introspection với Identity thật và từ chối token sau logout. |
| I09 | PASS | `RoleCollectionMigration.customize`, `RoleCollectionMigrationIntegrationTest` | Fixture giữ account, tenant, grant và scope qua hai lần backfill. Trên schema đầy đủ từ 2b95c96, cả ADMIN và STAFF cũ đăng nhập với UNASSIGNED, roles rỗng, không vào được API quyền nghiệp vụ. Restart MySQL giữ 8 account, 7 assignment và 2 audit đăng ký customer trong fixture vòng đời cuối. |
| I10 | PASS | `SecurityAuthorizationTest`, `InternalIntrospectionSecurityTest`, smoke HTTP Phase 3 | Smoke xác nhận pending và UNASSIGNED bị 403, Brand Admin khác tenant bị 403, tài khoản khóa/vô hiệu bị 401. JWT cũ đọc /me trả 401 sau duyệt role, đổi role, đổi mật khẩu và logout. |
| I11 | PASS | `identity.config.ApiDocsSecurityConfig`, Identity `pom.xml` | Identity Swagger UI xác thực tải 200, OpenAPI không xác thực bị từ chối. Spec loại các route nội bộ. |
| I12 | PASS | `service/AuthService.response`, `dto/response/AuthResponse` | Bổ sung roles, status, tenantId. Test login và đăng ký xác nhận các trường mới, giữ tokenType và role cũ. |
| I13 | PASS | `AuthService.register`, `AccountAdminService`, `AuditService.search` | Đọc audit qua HTTP trên MySQL thật và kiểm tra tám sự kiện, gồm tạo tài khoản, duyệt, từ chối, đổi vai trò và trạng thái khóa. Fixture xác nhận mật khẩu và token kiểm tra không xuất hiện trong kết quả audit. |
| I14 | PASS | `PasswordInput.encode`, `PasswordInputTest`, `AuthService`, `AccountAdminService` | Thống nhất giới hạn 72 byte UTF-8 khi ghi bcrypt, giữ min theo hợp đồng DTO từng luồng. Test 72 byte được chấp nhận và 73 byte bị chặn trước hash. |
| I15 | PASS | `UserQueryCountIntegrationTest.eagerCollectionsAreBatchFetchedAndCanBeMappedOutsideTheTransaction`, `AccountAdminService` | MySQL thật đo ở 65 fixture. 1/25/65 account dùng 6/6/14 câu SQL gồm COUNT. Mapper dùng được snapshot sau khi đóng session. Giữ EAGER với batch 32 và thêm transaction đọc cho list/detail. |
| I16 | PASS | `SecurityAuthorizationTest.fullSixRoleEndpointMatrixEnforcesSecurityConfig`, `AccessPolicyTest`, `RolePermissionsTest` | 35 test Identity trên source hiện tại đạt. Bảng endpoint bao phủ sáu role. Bài scope chạy tenant/location/machine cho từng role. Kiểm tra 37 permission và hợp của phép cấp quyền. Lỗi riêng ở Machine được theo dõi tại I07. |
| I17 | PASS | `controller/InternalIntrospectionController.introspect`, `InternalNotificationAuthorizationController` | Giữ xác thực key nội bộ. Test thiếu/sai key, thiếu Bearer, stale token và notification authorization đạt. |
| I18 | PASS | `AccountAdminService`, `AccountPrincipal`, `AccountResponse`, báo cáo package | Kiểm kê 57 file Java Identity. Bỏ các import cùng package và bản sao collection dư, giữ read transaction. Kiểm tra 62/62 file Java đã chuyển ở hai module và tổ chức package theo trách nhiệm. |
| I19 | PASS | `identity.config.ApiDocsSecurityConfig`, báo cáo ERD/package/security | Đã cập nhật OpenAPI, ma trận sáu role và permission, ERD, sơ đồ lớp, luồng JWT và vòng đời account. Spec runtime và cấu hình đã được kiểm chứng qua Gateway. |
| I20 | PASS | OpenAPI Kiosk/Mock Payment, MQTT simulator, `dispense-events.v1` và bảng `dispense_consumptions` | CUSTOMER tạo đơn/QR và thanh toán mock thành công qua các API của Kiosk/Mock Payment. Simulator trả DISPENSED. Kafka phát SUCCESS. Operation ghi một consumption, 50.000 → 49.880 mL. Callback lặp giữ nguyên số dòng và lượng tồn. |

| Hạng mục | Tổng | PASS | FAIL | BLOCKED |
|---|---:|---:|---:|---:|
| API Gateway | 13 | 13 | 0 | 0 |
| Identity Service | 20 | 19 | 0 | 1 |
| Tổng cộng | 33 | 32 | 0 | 1 |

## Chạy nghiệm thu cuối

Identity 90/90 và Gateway 24/24 với MySQL và Redis thật, không skip. DDL bảy bảng và bằng chứng bốn FK nằm trong báo cáo database.

## Chốt bàn giao

Giữ **32 PASS, 0 FAIL, 1 BLOCKED**. [I07 đã được ghi riêng để giao nhóm Machine Service](I07-MACHINE-SERVICE-HANDOFF.md). Danh sách đường dẫn đề xuất commit và các giới hạn của kiểm toán nằm trong [báo cáo bàn giao](FINAL-REFACTOR-REPORT.md).

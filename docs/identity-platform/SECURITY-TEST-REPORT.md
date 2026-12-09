# Báo cáo kiểm thử TV1

| Lượt | Identity đạt / lỗi / skip | Gateway đạt / lỗi / skip |
|---|---:|---:|
| Baseline Maven | 71 / 0 / 3 | 19 / 0 / 1 |
| Maven verify sau refactor package | 73 / 0 / 3 | 19 / 0 / 1 |
| Maven verify cuối | 75 / 0 / 3 | 19 / 0 / 1 |

Gateway JavaScript metrics đạt 4/4 với Node v24.18.0 và `--test-isolation=none`. Chế độ mặc định bị sandbox chặn tiến trình con bằng EPERM trước khi test chạy.

- Identity. AuthServiceTest kiểm tra login, đăng ký và inactive. IdentityPhaseTwoIntegrationTest và SecurityAuthorizationTest kiểm tra chính sách servlet. InternalIntrospectionSecurityTest kiểm tra Bearer, missing/wrong key, token cũ, khóa tài khoản và tenant đình chỉ.
- RBAC. RolePermissionsTest và AccessPolicyTest kiểm tra role, grant và scope ở cấp đơn vị. TokenVersionTest xác nhận thu hồi khi đổi role, đổi tenant, disable và không thể sửa role qua getter.
- Gateway. GatewayTrustBoundaryFilterTest kiểm tra header và route nội bộ. GatewayRateLimitFilterTest có 7 test, gồm HTTP 429 và đường lỗi khi Redis unavailable. ApiGatewayApplicationTest có 8 test cho routing, forwarding, CORS và console.
- Kiểm thử thực tế còn thiếu. Redis Testcontainers, migration và restart MySQL, frontend, downstream regression, timeout trên upstream chậm, Swagger và bảo vệ Actuator.

Docker Engine 28.5.1 chạy được qua escalation. Automatic approval review từ chối gắn host Docker socket vào Maven container vì cấp quyền rộng với tài nguyên Docker hiện có. Bốn test Redis dùng Testcontainers bị skip khi Maven chạy không có socket.

Lượt cuối cùng báo BUILD SUCCESS ở cả hai module. JwtServiceSecurityTest kiểm tra hết hạn và chữ ký bằng khóa khác. Tổng lượt cuối, gồm JavaScript, là 98 PASS, 0 FAIL, 4 SKIPPED.

## Phase 2

Bốn integration test Redis đã chạy thành công với Redis 7.4 riêng, không gắn Docker socket. Test MySQL 8.4 kiểm tra migration chạy hai lần trên fixture có ADMIN, STAFF, sáu role và dữ liệu đa vai trò. Đây là fixture hai bảng; chưa cung cấp kiểm chứng full-stack cho toàn bộ các quan hệ của schema Identity.

Kiosk Web qua 4/4. Admin Web qua 7/8, với lỗi assertion `Should exclude MACHINE_CONFIGURE` ở `rbacAndApi.test.ts:83`. `git diff 2b95c96 -- frontend` rỗng, nên lỗi nằm trong phiên bản frontend cơ sở. Hai suite chạy bằng `node --test --test-isolation=none tests/*.test.ts`.

Auto-review từ chối phương án migration khởi động có DDL đổi tên cột và DML xóa assignment vì phạm vi ảnh hưởng dữ liệu. Phase 2 dùng migration chèn bổ sung có điều kiện để giữ dữ liệu cũ.

Maven clean verify cuối đạt 79/79 Identity và 22/22 Gateway, 0 lỗi và 0 skip. Gateway xác nhận HTTP 504 và CORS origin số 5. Tổng quan Java và Node gồm 116 PASS, 1 FAIL frontend cơ sở, 0 SKIPPED, trước khi tính regression downstream.

## Regression downstream

| Module | PASS | FAIL | SKIPPED |
|---|---:|---:|---:|
| Catalog | 14 | 0 | 0 |
| Machine | 29 | 1 | 0 |
| Order | 18 | 0 | 0 |
| Operation | 20 | 0 | 0 |
| Reporting | 10 | 0 | 0 |
| Notification | 8 | 0 | 0 |
| Tổng | 99 | 1 | 0 |

Chạy tuần tự Maven `-Dtest=*Security*Test,*Introspection*Test,*AuthorizationClientTest`. Lượt offline thiếu parent POM Spring Boot, lượt online qua được bước resolve dependency. MachineSecurityIntegrationTest.technicianUnassignedMachineIsBlocked thất bại ở assertion HTTP 403. Test stub client introspection và checkout Machine không có diff so với 2b95c96. Đây là kiểm chứng suite của từng module, chưa phải smoke liên service qua Kafka/MQTT.

Tổng các suite Java và Node đã chạy ở Phase 2 là 215 PASS, 2 FAIL (Admin Web và Machine), 0 SKIPPED. Kết quả này không tính các lượt trước khi sửa lỗi biên dịch test.

## Smoke HTTP

Lượt trên schema MySQL mới chạy hai JAR cùng Redis cô lập. Identity và Gateway health trả 200. Đăng ký customer trả 201 và trạng thái ACTIVE. /me trả 200, logout trả 204, rồi cùng Bearer trả 401. Đăng ký staff trả 201 với trạng thái UNASSIGNED và roles rỗng. Các tiến trình và container test được dừng sau lượt kiểm chứng.

Lượt nâng cấp full schema build từ git archive 2b95c96, khởi động bản cơ sở trên MySQL test và đăng ký STAFF cũ (201). Bản mới dùng cùng schema, health 200 và STAFF cũ đăng nhập 200 với UNASSIGNED và roles rỗng. Gateway health 200, đăng ký 201, /me 200, logout 204, JWT thu hồi 401. Lượt này clean verify lại 79 Identity và 22 Gateway, đủ bốn test Redis và test MySQL.

## Phase 3 · kiểm tra đối chứng và broker

- Admin Web từ `git archive 2b95c96` chạy 8 test, 7 đạt và 1 lỗi. `rbacAndApi.test.ts:83` yêu cầu loại `MACHINE_CONFIGURE`, nhưng `brandDelegablePermissions` vẫn giữ quyền này. Cần thống nhất hợp đồng delegation giữa nhóm Admin Web và Identity trước khi thay đổi.
- Machine Service từ `git archive 2b95c96` chạy riêng `technicianUnassignedMachineIsBlocked` và tái hiện 200 thay vì 403. `MachineAuthorization.requireMachineScope` chỉ so khớp khi `machineIds` không rỗng, nên scope trống qua kiểm tra nếu các điều kiện còn lại đạt.
- Kafka 3.9.1 độc lập tạo ba topic `payment-events.v1`, `dispense-events.v1` và `machine-alert.v1`. Producer và consumer đối chiếu đúng một payload trên từng topic.
- Mosquitto 2.0.22 độc lập dùng đúng config và ACL repo. Backend nhận heartbeat từ thiết bị 9101. Broker từ chối client ẩn danh và chặn publish của thiết bị 9101 sang topic 9102.
- `docker compose --profile monitoring config --quiet` và `promtool check config --syntax-only` đạt. Kafka và MQTT ở trên là round-trip cấp broker. Kiểm chứng event nghiệp vụ từ producer ứng dụng tới consumer ứng dụng cần fixture riêng.

Lượt tích hợp Spring Security ban đầu làm ba test Gateway trả 500 khi filter sửa header chỉ đọc. GatewayTrustBoundaryFilter đã tạo bản sao sau firewall và vẫn loại các header định danh phía client. Sau sửa, toàn bộ 22 test Gateway và 82 test Identity chạy thành công, gồm MySQL và bốn test Redis, không skip. [Spring Security issue #16013](https://github.com/spring-projects/spring-security/issues/16013)

Lượt Phase 3 cuối chạy 82/82 Identity và 22/22 Gateway, 0 skip. Legacy ADMIN và STAFF đăng nhập 200 với UNASSIGNED. ADMIN legacy bị 403 ở /api/platform/users. STAFF legacy bị 403 ở platform, brand và audit. Swagger UI hai service trả 200 khi dùng Basic hợp lệ. Metrics không có credential trả 401, Platform JWT trả 200, Prometheus query trả 2 target TV1 UP. IdentityReportingIntegrationTest chạy với Identity thật và đạt 1/1, gồm Bearer thu hồi sau logout.

## Phase 3 · toàn bộ suite downstream và frontend

| Suite | PASS | FAIL | SKIPPED |
|---|---:|---:|---:|
| Catalog | 84 | 0 | 5 |
| Machine | 71 | 1 | 8 |
| Order | 67 | 0 | 2 |
| Operation | 283 | 0 | 8 |
| Reporting | 193 | 0 | 9 |
| Notification | 85 | 0 | 1 |
| Tổng downstream | 783 | 1 | 33 |
| Gateway JS metrics | 4 | 0 | 0 |
| Admin Web | 7 | 1 | 0 |
| Kiosk Web | 4 | 0 | 0 |

Không dùng bộ lọc tên test cho sáu suite Maven này. 33 skip đến từ điều kiện môi trường của test có sẵn, gồm Testcontainers và tích hợp opt-in. Docker socket không được mount. Reporting/Identity được bật và chạy riêng đạt 1/1 trong smoke. Redis/MySQL thật của TV1 và các bài kiểm tra broker độc lập cũng đã chạy. Các bài đó không thay thế cho những suite downstream còn skip.

Lượt HTTP vòng đời cuối xác nhận X-Request-Id xuyên Gateway → Identity, đủ năm trạng thái tài khoản, pending/chéo tenant 403, khóa/vô hiệu 401, thu hồi JWT sau duyệt, đổi role và đổi mật khẩu. Audit truy vấn được đủ 8 sự kiện và không thấy mật khẩu fixture hoặc token kiểm tra.

## Phase 4 · phân tích hai lỗi baseline

| Baseline đã tái hiện | Nguồn và nguyên nhân | Mức độ và bản sửa đề xuất |
|---|---|---|
| Admin Web `Should exclude MACHINE_CONFIGURE` | `frontend/admin-web/src/config/rbac.ts:34`, `brandDelegablePermissions`, lọc quyền nền tảng, nhóm high-risk và hai quyền quản trị; `MACHINE_CONFIGURE` không thuộc nhóm bị lọc. Kỳ vọng nằm tại `frontend/admin-web/tests/rbacAndApi.test.ts:75–83`. `RolePermissions.mayBrandDelegate` ở Identity cũng cho phép giá trị này theo chính sách hiện tại. | Mâu thuẫn hợp đồng ủy quyền, có thể cho nhân sự cấp dưới nhận quyền cấu hình máy. Xác nhận với chủ sở hữu RBAC liệu quyền có dành riêng cho quản trị. Nếu phải cấm, đồng bộ backend và UI rồi kiểm tra API grant trả 403, giữ quyền sử dụng trực tiếp của Brand Admin theo quyết định nghiệp vụ. |
| Machine Service kỹ thuật viên không có machine assignment trả 200 | `services/machine-service/src/main/java/com/scentstation/security/MachineAuthorization.java:130`, `requireMachineScope` chỉ so membership nếu tập `machineIds` không rỗng. Test `MachineSecurityIntegrationTest.technicianUnassignedMachineIsBlocked` tái hiện trên archive 2b95c96. | Lỗi kiểm soát phạm vi nội tenant. Bổ sung điều kiện fail-closed cho kỹ thuật viên thuần khi danh sách machine rỗng hoặc thiếu machine đích, áp dụng ở helper chung để detail/list/alert/device action đồng nhất. Thêm regression cho sai tenant/location/machine và tổ hợp vai trò quản lý. Giữ I07 BLOCKED cho tới khi nhóm Machine sửa và chạy lại. |

Phép đo Hibernate dùng MySQL schema riêng với 65 người dùng có đủ bốn collection. Chọn 1/25/65 account kèm COUNT lần lượt chuẩn bị 6/6/14 câu SQL. Chuyển đổi AccountResponse sau khi đóng transaction thành công vì các tập được nạp EAGER theo `@BatchSize(32)`. Bài kiểm tra giới hạn query count có thể phát hiện hồi quy thành một truy vấn cho mỗi account.

Phase 4 tiếp tục trên cùng HEAD. Gateway Windows portable `clean verify` chọn 23 test gồm Spring HTTP Gateway, rate-limit, trust boundary và resolver, tất cả đạt. Redis integration thật đã đạt trong lượt Docker Phase 4 trước thay đổi cuối. Identity portable chạy 35 test RBAC và endpoint, tất cả đạt. Kiosk 4/4, Gateway JS 4/4, Mock Payment Web 4/4, unit CommandProcessor 4/4. Simulator trên broker MQTT loopback nhận và phát heartbeat/telemetry, trả DISPENSED với 49,88 ml còn lại sau một lần mô phỏng, rồi phát lại cùng response với lệnh trùng mà lượng không đổi. Harness còn lỗi teardown hoặc chưa thấy ACK ghi xuống journal, nên chưa coi là PASS toàn chuỗi.

Gateway JAR bật thật trên loopback với cổng Redis không có listener: `/actuator/health/liveness` trả 200, Swagger với cấu hình credential trống trả 401, POST login trả 503 `RATE_LIMIT_UNAVAILABLE` và body có requestId. Đây là kiểm tra lỗi kết nối TCP thật với Gateway đã build.

Order Service portable chạy `PaymentControllerTest` (21) và `DispensingServiceTest` (5), tất cả đạt. Các ca xác nhận callback giả lập, chống xử lý trùng và logic điều phối xịt độc lập. Không gộp các ca theo module thành bằng chứng luồng kiosk qua tất cả backend.

Docker Engine vẫn không phản hồi sau sáu lần kiểm tra sau khi dừng riêng distro `docker-desktop` và mở lại Docker Desktop. Ma trận HTTP sáu backend và đo Introspection trên toàn tuyến vẫn chờ Docker.

## Nghiệm thu với Docker đã phục hồi

MySQL 8.4 và Redis 7.4 chạy trong fixture tách biệt. `clean verify` hoàn tất tuần tự với 90 test Identity và 24 test Gateway, không skip. Với Redis lỗi, Gateway runtime trả `503 RATE_LIMIT_UNAVAILABLE` ở lượt fixture HTTP đầu tiên.

### Location và Machine Scope · I07

Gateway → Machine trên fixture thật trả **200** khi được gán đúng máy và **403** khi sai location hoặc tenant. Kỹ thuật viên cùng tenant/location nhưng chưa được gán máy nhận **200**, tái hiện kết quả baseline `2b95c96`. `MachineAuthorization.requireMachineScope` chỉ kiểm tra membership khi `machineIds` có phần tử. Ảnh hưởng là quyền truy cập máy nội tenant bị mở rộng khi scope rỗng. Đề xuất áp dụng fail-closed ở helper chung cho kỹ thuật viên thuần và kiểm thử vai trò kết hợp. I07 giữ BLOCKED vì Machine Service ngoài phạm vi TV1.

### Ma trận JWT và số lượt gọi HTTP

Đo theo chênh lệch bộ đếm `http_server_requests_seconds_count` trên Identity, trước và sau từng request. Cột gọi thẳng đo cùng API qua cổng loopback của backend trong fixture, để xác định phần Introspection thuộc backend. Hết hạn dùng JWT fixture có chữ ký hợp lệ và `exp` trong quá khứ. Thu hồi dùng logout HTTP `204`, sau đó gửi lại chính JWT đó.

| Backend | API GET qua Gateway | Hợp lệ | Thiếu JWT | Hết hạn | Đã thu hồi | Introspection hợp lệ qua Gateway | Gọi thẳng backend | Thiếu / hết hạn / thu hồi |
|---|---|---:|---:|---:|---:|---:|---:|---|
| Catalog | `/api/products?tenantId=…` | 200 | 401 | 401 | 401 | 2 | 1 | 0 / 2 / 2 |
| Machine | `/api/machines?tenantId=…` | 200 | 401 | 401 | 401 | 2 | 1 | 0 / 2 / 2 |
| Order | `/api/v1/orders/metadata/statuses` | 200 | 401 | 401 | 401 | 2 | 1 | 0 / 2 / 2 |
| Operation | `/api/maintenance/tickets?tenantId=…` | 200 | 401 | 401 | 401 | 2 | 1 | 0 / 2 / 2 |
| Reporting | `/api/reporting/transactions/summary?tenantId=…` | 200 | 401 | 401 | 401 | 1 | 0 | 0 / 1 / 1 |
| Notification | `/api/notifications?tenantId=…` | 200 | 401 | 401 | 401 | 1 | 0 | 0 / 1 / 1 |

Reporting gọi thêm một lần `GET /api/auth/me`. Notification gọi thêm một lần `POST /internal/notifications/authorize-user`. Cả hai lần gọi được xác nhận bằng metric riêng. Gateway có đúng một lượt Introspection trên request bearer ở mỗi tuyến đã đo. Lượt xác thực độc lập của backend vẫn thực thi. Unit test xác nhận ba subscriber cùng exchange chia sẻ một lượt, exchange tiếp theo gọi lại và nhận kết quả thu hồi.

### Luồng CUSTOMER đến tồn kho · I20

Đã chạy liên tục qua Gateway bằng cùng các endpoint HTTP mà Kiosk và Mock Payment gọi. Đăng ký CUSTOMER trả `201`. Đọc máy, slot, danh mục và giá trả `200`. Tạo đơn TRIAL trả `201`. Tạo QR, tra cứu QR và xác nhận Mock Payment trả `200`, trạng thái chuyển `PENDING → PAID`. Fixture dùng origin HTTP riêng đúng ràng buộc của `PaymentService.normalizeBaseUrl`. Giá trị Compose mặc định ở baseline `http://localhost:3000/mock-payment` không đạt ràng buộc origin root. Cấu hình dự án được giữ nguyên.

Machine điều khiển simulator 9101 qua Mosquitto và ACL của dự án. Poll đơn trả `200 DISPENSED`. Kafka `dispense-events.v1` chứa một event v1 có `dispenseType=CUSTOMER`, `result=SUCCESS`, `commandId=4530dacc-cb70-4aed-b7ce-56af2746a83f`. Operation lưu đúng một dòng consumption ứng với command, với lượng trước/sau `50.000 → 49.880 mL` và `inventory_deducted=1`. File trạng thái simulator xác nhận còn `49.88 mL`. Gửi lại callback cùng event trả `200` và giữ một consumption cùng lượng tồn `49.880 mL`. Lượt thử dùng simulator, thanh toán mock và dữ liệu riêng trong fixture. Phần end-to-end drive qua API. Các test frontend kiểm tra riêng.

Lượt kiểm tra bổ sung `DEVICE_ALERT → Machine → Kafka → Notification` lưu được đúng một bản ghi Notification. Một quan sát riêng là `CommandProcessor.telemetry` của simulator chỉ gửi trọng lượng và trạng thái cho slot. `MachineMqttMessageHandler` yêu cầu `remainingPercent` dạng số, nên ghi log từ chối telemetry trong lượt fixture trước. Hai module này giữ nguyên code. Tồn kho nghiệp vụ trong luồng đã đạt được cập nhật qua Kafka.

Kiểm thử frontend sau fixture đạt Kiosk 4/4 và Mock Payment 4/4. Mock Payment chạy trong bản sao baseline tạm có sẵn Vitest. Cây mã nguồn hai frontend không thay đổi so với HEAD.

## Kiểm toán bàn giao

`docker compose --profile monitoring config --quiet` và `promtool check config --syntax-only` đạt. Chạy lệnh init nguyên bản trong BusyBox với hai tmpfs riêng và giá trị thử nghiệm xác nhận hai file có owner UID/GID `65534:65534`, mode `0400` và token Prometheus dài 64 ký tự. Hai backend TV1 chuyển sang scrape có xác thực rồi relabel về job `scentstation-services` để giữ truy vấn alert/dashboard hiện tại. Cấu hình sáu scrape target thành viên khác được đối chiếu bằng cấu trúc YAML và giữ nguyên.

Prometheus có thêm điều kiện chờ initializer hoàn tất. Nếu initializer lỗi, toàn bộ Prometheus có thể chưa khởi động. Kiểm chứng trong audit là cú pháp, so sánh YAML và chạy riêng initializer. Bằng chứng runtime TV1 của Phase 4 nằm ở trên. Không khởi động stack làm việc của nhóm trong lượt bàn giao.

Quét phạm vi commit đối với JWT ký sẵn, private key, credential token, URL có thông tin đăng nhập và file runtime. Không phát hiện bí mật thật hoặc JWT đã ký trong phạm vi bàn giao. Các literal trong test là dữ liệu kiểm thử. File cấu hình Identity có giá trị fallback DB phát triển được kế thừa từ baseline. Các biến môi trường và file bí mật thực tế được loại khỏi danh sách. Xem [bàn giao I07](I07-MACHINE-SERVICE-HANDOFF.md).

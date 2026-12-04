# Phase 3.1 · Hiệu năng và hồi quy Identity & Platform

Đối chứng `012f7bb`, ứng viên Java `2f6410a`. Hai checkpoint `f8000fa` và `046918d` vẫn trong lịch sử. Báo cáo [Phase 3](FINAL-VERIFICATION.md) chứa thử nghiệm HTTP trên cả hai nhánh và kết quả kiểm tra schema BE-FE nguyên bản.

## Thay đổi thực tế

- Batch bốn collection của tài khoản theo nhóm tối đa 32 để giảm các SELECT lặp khi đọc danh sách. Giữ fetch semantics, mapping và schema hiện có.
- Tính quyền hiệu lực bằng hợp các quyền mặc định của từng role, sau đó áp quy tắc explicit grants, quyền nhạy cảm và quyền platform. Test mới đối chiếu từng quyền với bộ kiểm tra đơn cho 256 tổ hợp role.
- Thêm thời gian xử lý Micrometer cho `identity.login`, `identity.jwt.verify` và `identity.permission.check`. Không dùng dữ liệu tài khoản, mật khẩu hoặc JWT làm nhãn. JwtService vẫn dùng parser có sẵn một lần cho mỗi request được xác thực. Cơ chế kiểm tra token hết hạn, giả, bị thu hồi và tenant bị tạm ngưng được giữ.
- Gateway phân loại route theo các segment đã decode và tái sử dụng prefix của nhóm giới hạn. Giữ contract, giới hạn, key Redis, timeout, CORS và chính sách retry. Prometheus đã xuất Gateway request metric trong cả hai phiên bản.
- Cache tenant vẫn tra trạng thái trực tiếp từ MySQL. TTL, key, cơ chế invalidation và Lua bảo vệ đăng nhập vẫn như trước. Audit search giữ lọc và phân trang ở MySQL.

### File Java từ `012f7bb` đến `2f6410a`

| File | Lý do |
|---|---|
| `identity-service/.../entity/User.java` | Batch bốn collection khi đọc nhiều tài khoản. |
| `identity-service/.../rbac/RolePermissions.java` | Hợp quyền bằng một lượt qua role. |
| `identity-service/.../rbac/RolePermissionsTest.java` | Đối chiếu quyền theo tổ hợp role và explicit grants. |
| `identity-service/.../service/AuthService.java` | Đo thời gian login qua registry Micrometer có sẵn. |
| `identity-service/.../config/JwtAuthenticationFilter.java` | Đo xác thực trong một lần parse, giữ kiểm tra DB hiện hành. |
| `identity-service/.../rbac/AccessPolicy.java` | Đo thời gian xử lý quyền. |
| `api-gateway/.../GatewayRateLimitFilter.java` | Bỏ ghép path đầy đủ trên route thông thường và lưu sẵn prefix bucket. |
| `api-gateway/.../GatewayRateLimitFilterTest.java` | Kiểm tra phân nhóm đúng với path mã hóa và prefix trùng chữ. |

Tổng cộng 8 file Java sửa, 114 dòng thêm và 33 dòng xóa. Không thêm hay xóa file Java. Các file bổ sung cho bàn giao là báo cáo này và [báo cáo Phase 3](FINAL-VERIFICATION.md). README và tài liệu Identity được cập nhật để trỏ đến kết quả và hướng dẫn đang dùng.

## Kiểm thử từ snapshot sạch

| Snapshot | Identity đạt / lỗi / bỏ qua | Gateway đạt / lỗi / bỏ qua | Package |
|---|---:|---:|---|
| main + hai module ứng viên | 64 / 0 / 0 | 19 / 0 / 0 | Hai JAR |
| BE-FE-full-services + hai module ứng viên | 64 / 0 / 0 | 19 / 0 / 0 | Hai JAR |

Mỗi lượt chạy 81 bài cũ và 2 bài mới, trong đó có 4 bài Redis Testcontainers. Phép đo tải tiếp theo chạy hai JAR thực tế với MySQL 8.4 và Redis 7.4 riêng. JVM giới hạn theo cùng cấu hình và chạy tuần tự để giảm nhiễu. Dữ liệu trước đo của bản cũ được dump từ fixture test rồi phục hồi vào một MySQL test mới cho ứng viên. Ứng viên chạy `ddl-auto=validate`, xác nhận lại 51 tài khoản, 51 audit event ban đầu và JWT của tài khoản bootstrap. Dữ liệu fixture dùng tmpfs. Stack demo và volumes hiện có được bảo toàn.

## Đo tải

Mỗi ô latency là average / P95 / P99 tính bằng ms. Mỗi mức 10, 20 và 50 chạy hai lượt có số request bằng mức đồng thời, cùng nhóm tài khoản. Giới hạn đăng nhập và Gateway được bật trong cả hai phiên bản. Access logger đặt mức WARN giống nhau trong fixture đo tải. Redis PING đo round trip với kết nối loopback mới. Một lần đo không đủ để tách hiệu ứng tải máy khỏi độ trễ toàn tuyến.

| Đồng thời | Luồng | Số mẫu mỗi bản | Trước ms | Sau ms | Throughput trước → sau, req/s |
|---:|---|---:|---:|---:|---:|
| 10 | Đăng nhập trực tiếp Identity | 20 | 415.93 / 493.69 / 505.67 | 394.15 / 428.96 / 464.26 | 21.94 → 23.53 |
| 10 | `/api/auth/me` trực tiếp Identity | 20 | 51.85 / 69.58 / 71.85 | 56.48 / 72.10 / 77.80 | 138.14 → 131.56 |
| 10 | Chi tiết tài khoản qua Gateway | 20 | 292.05 / 383.03 / 387.26 | 459.71 / 690.02 / 725.32 | 30.47 → 18.52 |
| 10 | Tìm tài khoản 25 mục qua Gateway | 20 | 927.43 / 1051.40 / 1081.40 | 767.04 / 911.78 / 924.91 | 10.43 → 11.32 |
| 10 | Tìm Audit Log qua Gateway | 20 | 362.33 / 403.22 / 431.23 | 502.62 / 690.67 / 707.14 | 24.33 → 18.57 |
| 10 | Danh sách tenant qua Gateway | 20 | 253.59 / 315.17 / 331.52 | 390.48 / 514.94 / 563.37 | 33.99 → 23.43 |
| 10 | Redis PING loopback | 20 | 38.45 / 39.71 / 40.85 | 23.60 / 37.99 / 40.05 | 247.33 → 322.39 |
| 20 | Đăng nhập trực tiếp Identity | 40 | 725.48 / 855.60 / 899.59 | 870.89 / 1048.14 / 1060.28 | 25.20 → 20.61 |
| 20 | `/api/auth/me` trực tiếp Identity | 40 | 78.27 / 121.00 / 133.41 | 123.16 / 206.13 / 218.48 | 142.20 → 82.18 |
| 20 | Chi tiết tài khoản qua Gateway | 40 | 499.26 / 633.76 / 758.17 | 415.92 / 591.70 / 631.83 | 32.92 → 40.33 |
| 20 | Tìm tài khoản 25 mục qua Gateway | 40 | 1784.69 / 2389.20 / 2698.45 | 602.83 / 763.95 / 853.44 | 9.65 → 28.24 |
| 20 | Tìm Audit Log qua Gateway | 40 | 903.88 / 1249.80 / 1270.82 | 876.67 / 1005.76 / 1156.32 | 20.18 → 21.42 |
| 20 | Danh sách tenant qua Gateway | 40 | 417.20 / 615.41 / 661.04 | 653.68 / 805.40 / 1002.13 | 39.45 → 27.75 |
| 20 | Redis PING loopback | 40 | 12.45 / 20.87 / 25.40 | 15.82 / 21.93 / 25.40 | 1023.42 → 738.07 |
| 50 | Đăng nhập trực tiếp Identity | 100 | 1173.60 / 1703.61 / 1990.62 | 2498.18 / 3344.02 / 4166.43 | 27.93 → 17.70 |
| 50 | `/api/auth/me` trực tiếp Identity | 100 | 121.80 / 180.25 / 181.21 | 87.73 / 115.91 / 123.64 | 250.30 → 276.44 |
| 50 | Chi tiết tài khoản qua Gateway | 100 | 751.76 / 1146.19 / 1273.87 | 1201.47 / 1866.87 / 2146.44 | 48.68 → 35.99 |
| 50 | Tìm tài khoản 25 mục qua Gateway | 100 | 1906.69 / 2632.97 / 2844.89 | 946.94 / 1363.81 / 1525.73 | 21.88 → 40.93 |
| 50 | Tìm Audit Log qua Gateway | 100 | 683.40 / 1041.14 / 1170.19 | 749.46 / 1161.71 / 1273.47 | 56.49 → 47.97 |
| 50 | Danh sách tenant qua Gateway | 100 | 485.08 / 861.70 / 928.52 | 576.61 / 903.76 / 994.87 | 78.88 → 65.65 |
| 50 | Redis PING loopback | 100 | 49.97 / 67.81 / 72.57 | 11.02 / 17.83 / 22.65 | 625.05 → 1789.45 |

Cả hai phiên bản ghi 1120 và 1120 phản hồi thành công, tương ứng 960 HTTP và 160 Redis PING mỗi bản. Tỷ lệ thất bại đo được là 0% ở cả hai bản. Không có 401, 403 hay 429 trong lượt đo tải hợp lệ. Những phản hồi 401, 403 và 429 được kỳ vọng và đã xác minh trong các ca bảo mật riêng của Phase 3, không cộng vào tỷ lệ lỗi tải.

| Đồng thời | Identity trước, CPU / RAM | Identity sau, CPU / RAM | Gateway trước, CPU / RAM | Gateway sau, CPU / RAM |
|---:|---:|---:|---:|---:|
| 10 | 255.34% / 365.91 MiB | 273.86% / 364.89 MiB | 114.25% / 249.28 MiB | 60.78% / 244.92 MiB |
| 20 | 327.86% / 382.88 MiB | 283.39% / 373.55 MiB | 92.59% / 259.83 MiB | 86.65% / 260.77 MiB |
| 50 | 297.15% / 384.58 MiB | 224.61% / 392.79 MiB | 99.84% / 268.87 MiB | 90.26% / 271.43 MiB |

CPU biểu diễn phần trăm của một lõi logic, lấy mức cao nhất qua các luồng HTTP ở mỗi mức đồng thời. RAM là working set lớn nhất trong các lần lấy mẫu trước và sau mỗi luồng, không phải đỉnh liên tục của tiến trình.

## Kết quả định lượng giữ lại

| Phép đo | Trước | Sau |
|---|---:|---:|
| SELECT cho API danh sách cũ, 51 tài khoản | 211 | 15 |
| SELECT cho API tìm kiếm, trang 25 mục | 108 | 12 |
| Hợp quyền RBAC, median ns/op | 4.610,75 | 2.467,17 |
| Chọn nhóm Gateway, median ns/op | 597,19 | 65,93 |

Đếm SQL theo chênh lệch `Com_select` sau warmup, bao gồm phần xác thực của cùng HTTP request trực tiếp vào Identity. Hai microbenchmark dùng JVM Java 21 với 7 mẫu sau 3 lượt warmup, 120.000 phép mỗi mẫu, cùng checksum từng cặp. Số liệu microbenchmark đo thành phần CPU riêng. Tìm kiếm tài khoản có P95 tại 50 đồng thời giảm từ 2632.97 xuống 1363.81 ms. Các luồng HTTP khác cho kết quả hỗn hợp, gồm login và chi tiết tài khoản ở 50 đồng thời chậm hơn trong lượt đo tuần tự.

Ba timer mới có mặt tại Prometheus của Identity sau thử nghiệm. Gateway request metric có mặt trước và sau.

### Đối chứng khởi động và login

Hai phiên bản được khởi động lại trên cùng một schema đã chuẩn bị, với `ddl-auto=validate` và cùng cấu hình JVM. Thời gian tính từ lúc tạo tiến trình đến khi health trả 200. Đây là một cặp đo.

| Service | Trước | Sau |
|---|---:|---:|
| Identity | 12,50 s | 12,75 s |
| Gateway | 7,39 s | 9,50 s |

Trong cùng fixture, sau warmup riêng cho mỗi phiên bản, chạy xen kẽ bốn lượt login ở 50 đồng thời. Mỗi lượt có 50 phản hồi 200 và dùng cùng nhóm tài khoản. Giới hạn Redis vẫn bật.

| Thứ tự | Bản | Average ms | P95 ms | P99 ms | Throughput req/s |
|---:|---|---:|---:|---:|---:|
| 1 | Trước | 1034,90 | 1358,55 | 1382,27 | 23,46 |
| 2 | Sau | 1469,98 | 1926,02 | 2004,53 | 20,80 |
| 3 | Sau | 1107,59 | 1456,25 | 1526,79 | 22,60 |
| 4 | Trước | 1540,11 | 1929,74 | 1947,88 | 18,99 |

Độ trễ login dao động ở cả hai phiên bản trên cùng fixture. Phép thử này không cho thấy cải thiện login nhất quán hoặc tái hiện độ chênh lớn của lượt đo tuần tự. Batch SQL, hợp quyền và phân nhóm route được giữ dựa trên các phép đo trực tiếp của từng phần.

## Điều kiện tích hợp và Phase 4

BE-FE nguyên bản vẫn thiếu `users.pending_approval`. Thử nghiệm `ddl-auto=validate` ở Phase 3 đã xác nhận lỗi trên MySQL test và kiểm tra cột vẫn vắng mặt sau khi ứng viên dừng. Phase 3.1 không thay đổi mapping cột. Việc chạy trên database BE-FE cũ khi giữ nguyên schema vẫn bị chặn. Các lỗi timeout Catalog/Reporting, Machine và unit test Admin Web baseline được liệt kê trong [báo cáo Phase 3](FINAL-VERIFICATION.md).

Phương án cần duyệt là xác nhận schema thực tế bằng truy vấn chỉ đọc. Nếu thiếu cột, thử migration một cột `BIT(1) NOT NULL DEFAULT 0` trên bản sao có dữ liệu giả hoặc sao lưu được duyệt, xác nhận dữ liệu cũ và các luồng duyệt, rồi phê duyệt riêng việc áp dụng. Phương án giữ nguyên schema là chỉ tích hợp cho database đã có cột từ main. Chưa chạy migration trên stack hiện tại.

Sau khi nhóm chốt schema và duyệt tích hợp, thành viên đồng bộ nhánh rồi build và chạy bằng quy trình hiện tại. Không thêm cấu hình bắt buộc cho consumer. Việc chạy cả stack và mở Admin Web/Kiosk Web của bản tích hợp thuộc Phase 4 và chưa thực hiện khi điều kiện schema chưa được quyết định.

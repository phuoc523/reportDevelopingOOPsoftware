# Báo cáo kiểm chứng cuối Identity & Platform

Checkpoint Phase 1 `f8000fa`, checkpoint Phase 2 `046918d` và commit source Phase 3 `012f7bb` đều nằm trong lịch sử nhánh `cleanup/phung-identity-platform`. Báo cáo ghi kết quả đo được trong Phase 3. [PR #10](https://github.com/phuoc523/reportDevelopingOOPsoftware/pull/10) giữ trạng thái Draft.

## File thay đổi từ checkpoint Phase 2

| Thao tác | File | Lý do |
|---|---|---|
| Sửa | `services/identity-service/src/main/java/com/scentstation/identity/service/AuthService.java` | Gỡ kiểm tra null đối với AuditService đã được inject bắt buộc và bỏ đối số audit dư. |
| Sửa | `services/identity-service/src/main/java/com/scentstation/identity/audit/AuditService.java` | Xóa tham số username không dùng. Audit đăng nhập tiếp tục ghi ID và kết quả. |
| Sửa | `services/identity-service/src/main/java/com/scentstation/identity/account/AccountAdminService.java` | Gỡ import thừa và kiểm tra role lặp sau `checkRoles`. |
| Sửa | `services/identity-service/src/main/java/com/scentstation/identity/account/AccountSearch.java` | Chuẩn hóa import kiểu `Set` trong tiêu chí lọc. |
| Sửa | `services/identity-service/README.md` | Cập nhật login Redis và các API tìm kiếm riêng. |
| Sửa | `services/api-gateway/README.md` | Cập nhật giới hạn theo nhóm và access log. |
| Sửa | `docs/identity-platform.md` | Sửa route duyệt và từ chối, mô tả phân trang, JWT, Redis và tích hợp. |
| Sửa | `docs/api-conventions.md` | Ghi hợp đồng lỗi, request ID và mã trạng thái hiện hành. |
| Sửa | `docs/redis/gateway.md` | Mô tả bucket theo nhóm, giới hạn và các trường access log. |
| Sửa | `architecture/identity-service/sequence-diagram.puml` | Bổ sung kiểm tra hạn mức Redis trước thao tác xác thực. |
| Sửa | `architecture/api-gateway/trust-boundary-sequence.puml` | Cập nhật thứ tự xử lý request ID, lọc header, giới hạn và định tuyến. |
| Sửa | `README.md` | Liên kết báo cáo kiểm chứng cuối. |
| Thêm | `docs/identity-platform/FINAL-VERIFICATION.md` | Ghi các phép thử, kết quả và điều kiện tích hợp. |

Phase 3 không xóa file. Danh sách thay đổi trước đó nằm trong [bàn giao Phase 1](CLEANUP-HANDOFF.md) và lịch sử từ `f8000fa` đến `046918d`.

## Chức năng và hợp đồng hiện hành

- Giữ các API đăng ký, đăng nhập, đăng xuất, đổi tên đăng nhập, đổi mật khẩu, quản trị tài khoản, xét duyệt nhân viên, quản trị tenant và Audit Log gần nhất. API danh sách cũ vẫn trả về mảng.
- Giữ ba API tìm kiếm Phase 2 cho tài khoản platform, tài khoản brand và Audit Log. API lấy principal cho các consumer vẫn trả `id`, `username`, `tenantId`, `roles`, `grants`, `locationIds` và `machineIds`.
- `/api/auth/me` và introspection chỉ trả role đã có hiệu lực. Reporting dùng trực tiếp role từ `/me` để cấp quyền. Với nhân viên chờ duyệt, admin vẫn xem được role đề nghị trên bản ghi quản trị. UI hiện tại dùng role hiệu lực ở màn hình chờ và hiển thị `STAFF`. JWT cũ thiếu `userId` và JWT phát hành khi đang chờ duyệt cần đăng nhập lại.
- Giữ bộ đếm đăng nhập Redis, cache hồ sơ tenant, rate limit theo nhóm Gateway, các phản hồi lỗi Phase 2 và access log theo request ID.

## Cách tạo bằng chứng

Tạo hai thư mục riêng từ `git archive 327a105` và `git archive 38e4e90`. Chồng đúng hai thư mục `services/identity-service` và `services/api-gateway` từ archive commit `012f7bb`. Phần còn lại của từng snapshot giữ mã nguồn của nhánh gốc. Các bài test consumer chạy với source gốc của từng nhánh và dựng fixture của chúng.

| Snapshot | Identity | Gateway | Đóng gói |
|---|---:|---:|---|
| Checkpoint Phase 2 `046918d` | 63/63 | 18/18 | Chạy `mvn test` |
| `main` `327a105` + hai module `012f7bb` | 63/63 | 18/18 | Hai JAR từ `mvn package` |
| `BE-FE-full-services` `38e4e90` + hai module `012f7bb` | 63/63 | 18/18 | Hai JAR từ `mvn package` |

JDK 21 chạy toàn bộ 81 ca ở mỗi lượt, bao gồm 77 ca trước đó và 4 ca Redis Testcontainers, với số bỏ qua bằng 0.

## Runtime MySQL và Redis

Mỗi snapshot chạy hai JAR build từ chính snapshot đó, nối với MySQL 8.4 và Redis 7.4 dùng một lần. Fixture dùng tmpfs và cổng loopback tạm, sau đó được dọn. Docker Compose của cả hai snapshot qua `config --quiet` với cùng tệp môi trường local được đọc tại chỗ.

| Kiểm tra | main | BE-FE-full-services |
|---|---:|---:|
| HTTP với MySQL và Redis thật trên schema test mới | 46/46 | 46/46 |
| Package và route Gateway trong các test của module | Đã chạy | Đã chạy |

HTTP smoke bao gồm đăng ký khách hàng, xác thực, quản trị và lọc tài khoản, cập nhật hồ sơ tenant có cache, tạo yêu cầu nhân viên, chặn quyền trước khi duyệt, duyệt và thu hồi JWT, đổi mật khẩu, đăng xuất, truy vấn Audit có kiểm tra tenant, thắt hạn mức Redis với `Retry-After`, và từ chối JWT của tenant bị tạm ngưng. Gateway cũng được kiểm tra khi cấp request ID và giữ introspection ở địa chỉ nội bộ.

Kiểm tra schema riêng dùng JAR Identity nguyên bản `38e4e90` để tạo schema BE-FE trên một MySQL dùng một lần. Truy vấn `information_schema` xác nhận cột `users.pending_approval` vắng mặt. Khi khởi động ứng viên trên schema đó với `ddl-auto=validate`, Hibernate báo thiếu chính cột này. Truy vấn sau phép thử vẫn cho thấy cột vắng mặt. Không có migration nào được chạy.

## Kết quả từ mã của các module còn lại

| Ca được chọn | Main đạt / lỗi / bỏ qua | BE-FE đạt / lỗi / bỏ qua |
|---|---:|---:|
| Catalog, hợp đồng Identity và bảo mật | 13 / 1 / 0 | 13 / 1 / 0 |
| Machine, hợp đồng Identity và bảo mật | 28 / 2 / 0 | 30 / 0 / 0 |
| Order, hợp đồng Identity và bảo mật | 18 / 0 / 0 | 18 / 0 / 0 |
| Operation, hợp đồng Identity và bảo mật | 20 / 0 / 0 | 20 / 0 / 0 |
| Reporting, hợp đồng Identity và bảo mật | 23 / 1 / 1 | 23 / 1 / 1 |
| Notification, hợp đồng Identity và bảo mật | 8 / 0 / 0 | 8 / 0 / 0 |
| Admin Web | 7 / 1 / 0 | 8 / 0 / 0 |
| Kiosk Web | 4 / 0 / 0 | 4 / 0 / 0 |
| Nghiệp vụ chọn lọc backend và simulator | 70 / 0 / 0 | 70 / 0 / 0 |

Các bài timeout của Catalog và Reporting nhận `CancellationException` trong cả hai snapshot thay cho kiểu lỗi được test mong đợi. Main còn có ca timeout tương tự ở Machine, ca quyền của kỹ thuật viên chưa được gán máy nhận HTTP 200 thay vì 403, và ca Admin Web không khớp về `MACHINE_CONFIGURE`. Những kết quả này xuất hiện khi dùng source và test gốc của từng nhánh, không nối với ứng viên Identity. Bài kiểm tra quyền Machine tương ứng đạt trên BE-FE. Phase 3 giữ nguyên các module này.

Các ca nghiệp vụ được chọn kiểm tra sản phẩm, đơn hàng, thanh toán, lệnh phun, vòng đời tồn kho, tổng hợp dashboard, API thông báo và simulator. Đây là bằng chứng kiểm thử theo module cùng với smoke HTTP của Identity/Gateway. Hành trình từ UI qua tất cả service đến thanh toán và thiết bị thật chưa được chạy trọn trong một stack end-to-end.

## Tích hợp và chạy lại

Sau khi nhóm duyệt và đưa commit vào nhánh sử dụng, đồng bộ nhánh theo quy trình Git hiện có. Với `main` đã có schema của luồng duyệt nhân viên, dựng lại hai image bằng lệnh Compose cũ và dùng [hướng dẫn smoke test](../identity-platform.md). Dùng lại cấu hình hiện có của stack.

Với database tạo từ `BE-FE-full-services` cũ, cột `users.pending_approval` là điều kiện tích hợp. Mapping gốc `38e4e90` chưa có cột này, còn ứng viên dùng cột để giữ luồng xét duyệt từ `main`. Khi database thực tế thiếu cột và quy định giữ nguyên schema vẫn áp dụng, việc triển khai vào database đó bị chặn.

Để chạy lại suite 81 ca, dùng JDK 21 và Docker Engine đã hoạt động. Chạy Maven trực tiếp từ snapshot để Testcontainers có thể khởi động fixture Redis.

```powershell
mvn -B -ntp -f services/identity-service/pom.xml test
mvn -B -ntp -f services/api-gateway/pom.xml test
```

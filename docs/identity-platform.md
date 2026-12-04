# Identity Service và API Gateway

Identity quản lý tài khoản, JWT, phê duyệt nhân viên, vai trò, phạm vi thương hiệu và nhật ký. Gateway định tuyến API công khai, xử lý CORS và giới hạn lưu lượng. Cấu hình local mặc định dùng Gateway tại cổng 8080 và Identity tại cổng 8081.

## Demo và kiểm thử

Tại thư mục gốc, với Docker Desktop và stack ScentStation đã chạy:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\Test-IdentityPlatform.ps1
```

Lệnh chạy Maven với Java 21 trong container giới hạn 2 CPU và 2 GiB, sau đó thử các endpoint chỉ đọc qua Gateway. Dùng `-TestsOnly` nếu stack chưa chạy, hoặc `-SmokeOnly` để kiểm tra riêng stack đang chạy. `-GatewayUrl` cho phép trỏ tới cổng local khác. Testcontainers Redis yêu cầu chạy Maven bên ngoài container trong môi trường có Docker khả dụng. Runner giới hạn bộ nhớ dành cho bước test, còn mức sử dụng của full stack phụ thuộc các profile đang chạy.

## Tài khoản và phiên

| Endpoint | Hành vi |
|---|---|
| `POST /api/auth/register` | Tạo khách hàng và cấp JWT. |
| `POST /api/auth/register-staff-account` | Tạo tài khoản nhân viên chưa gán thương hiệu, với vai trò `STAFF` và quyền rỗng. |
| `POST /api/auth/staff-role-request` | Nhân viên chưa gán gửi một yêu cầu cho thương hiệu đang hoạt động và nhận JWT chờ duyệt. |
| `POST /api/auth/register-staff` | Luồng trực tiếp tạo tài khoản chờ duyệt chưa kích hoạt. |
| `POST /api/auth/login` | Đăng nhập bằng tên và mật khẩu. |
| `GET /api/auth/me` | Trả về vai trò và quyền đang có hiệu lực. |
| `POST /api/auth/change-username`, `change-password`, `logout` | Quản lý thông tin và phiên. |

Quản trị viên xử lý yêu cầu qua `POST /api/brand/users/{id}/approve`, `POST /api/brand/users/{id}/reject` hoặc các route tương ứng dưới `/api/platform/users`. Tài khoản chờ duyệt có vai trò hiệu lực `STAFF`, quyền và phạm vi vận hành rỗng. Quản trị viên vẫn xem được vai trò được đề nghị trong danh sách tài khoản. Khi duyệt, phiên chờ duyệt bị thu hồi và nhân viên đăng nhập lại để nhận quyền. Khi từ chối, tài khoản bị khóa và yêu cầu vai trò, quyền tường minh, phạm vi máy và địa điểm bị gỡ.

Identity giới hạn 8 lượt đăng nhập trong 5 phút theo tài khoản, tính cả lượt thành công. Yêu cầu quá hạn mức trả `429` và `Retry-After`. Khi Redis không khả dụng, đăng nhập trả `503`. Đổi mật khẩu và đăng xuất thu hồi toàn bộ JWT cũ của tài khoản.

JWT được ký bằng secret đã cấu hình. Identity đối chiếu chữ ký, thời hạn, định danh tài khoản và phiên bản phiên với trạng thái hiện hành. Sau khi triển khai, người dùng có JWT cũ thiếu `userId` cần đăng nhập lại một lần. Dữ liệu duyệt, trạng thái khóa, vai trò và phạm vi đến từ Identity. Các dịch vụ nội bộ lấy principal qua `POST /internal/auth/introspect` với bearer token và khóa liên dịch vụ.

## Phạm vi thương hiệu và Redis

Identity đối chiếu trạng thái tenant từ MySQL trên các yêu cầu xác thực có tenant. Cache Redis lưu snapshot hồ sơ hiển thị theo mã định danh tenant. Gateway dùng Redis để đếm yêu cầu theo principal đã xác minh hoặc địa chỉ kết nối cho người dùng ẩn danh. Xem [hành vi của Gateway](redis/gateway.md), [quy ước API](api-conventions.md) và [UML Identity](../architecture/identity-service/README.md).

## Tìm kiếm và phân trang

Dùng `GET /api/platform/users/search` hoặc `GET /api/brand/users/search` với `q`, `role`, `active`, `locked`, `pendingApproval` và `tenantId` tùy chọn. Dùng `GET /api/audit/search` với `q`, `action`, `outcome`, `targetType`, `actorId`, `tenantId`, `from` và `to` tùy chọn. Khoảng thời gian Audit tính từ `from` và loại trừ `to`, theo ISO 8601.

Các API tìm kiếm trả về `items`, `page`, `size`, `totalElements` và `totalPages`. Trang bắt đầu từ 0, mặc định 25 và tối đa 100 mục. Các API danh sách cũ tiếp tục trả về mảng.

## Tích hợp

Sau khi nhóm duyệt và tích hợp nhánh cleanup, thành viên đồng bộ nhánh làm việc bằng Git và dùng lại lệnh khởi động hiện tại. Với stack Docker Compose đang chạy, cập nhật hai image bằng `docker compose up -d --build identity-service api-gateway` và chạy smoke test theo hướng dẫn trên. Background service và thông tin cấu hình vẫn lấy từ stack hiện hành.

Với database tạo từ bản `BE-FE-full-services` cũ, đối chiếu sự tồn tại của `users.pending_approval` trước khi chạy lại Identity. Mapping của nhánh BE-FE gốc chưa có cột này, còn luồng duyệt nhân viên từ `main` sử dụng nó. Nếu cột chưa có và yêu cầu giữ nguyên schema vẫn áp dụng, việc triển khai vào database đó đang bị chặn. Kết quả trên database test mới không thay thế bước đối chiếu này.

Bản cập nhật Identity tự xử lý migration cột này khi được phép khởi động trên schema cũ. Xem [phương án migration và kiểm chứng backup](identity-platform/PENDING-APPROVAL-MIGRATION.md) trước khi áp dụng lên database live.

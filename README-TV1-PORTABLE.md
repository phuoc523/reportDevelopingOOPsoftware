# ScentStation TV1 Portable — preview 2026-12-09

Phạm vi: Identity + API Gateway + MySQL local + Redis riêng trên WSL. Không khởi động Catalog, Machine, Order, Operation, Reporting, Notification, IoT hoặc frontend. Không thay đổi Docker Compose hay launcher gốc.

**Trạng thái:** bản dự thảo tạo từ bốn launcher đã cung cấp. Chưa chạy PowerShell/Windows, chưa chứng minh build, bootstrap, BCrypt, WSL forwarding, smoke test hay shutdown trên máy mới. Máy hiện tại đã PASS 13/13 với launcher gốc, không phải bản này. Không phát hành như bản final trước khi kiểm thử.

## Cài vào repository (không ghi đè launcher gốc)

Giải nén ZIP vào thư mục gốc repo, nơi có `services/identity-service/pom.xml` và `services/api-gateway/pom.xml`. ZIP chỉ thêm `RUN-TV1.ps1`, `README-TV1-PORTABLE.md`, `scripts/tv1-portable/`. Không dùng `-Force` nếu đã tồn tại các file này. Không chép file DPAPI, database, `.env` thật hoặc JAR không rõ nguồn gốc từ máy Phùng.

## Điều kiện máy mới

- Windows PowerShell 5.1, JDK 21, MySQL Server 8.0 (chỉ cần binaries, không cần dùng mật khẩu server có sẵn), WSL2 Ubuntu/Debian riêng với Redis 7.x. Maven 3.x hoặc Maven Wrapper khi thiếu JAR; lần build đầu cần mạng/cache Maven và dependencies của repo. Không cần Docker cho launcher; một số test Testcontainers có thể không chạy khi Docker tắt.
- Java và Maven qua PATH/JAVA_HOME/MAVEN_HOME hoặc chỉ định `-JavaHome`, `-MavenHome`. MySQL qua PATH/MYSQL_HOME/thư mục cài phổ biến hoặc `-MySqlBin` (thư mục chứa mysqld.exe, mysql.exe, mysqladmin.exe).
- Distro mặc định `TV1-Portable-Redis`. Có thể chỉ định distro Ubuntu/Debian khác **dành riêng cho TV1**, không dùng distro có dữ liệu Redis của dự án khác. Cài WSL và distro theo hướng dẫn Microsoft; trong distro riêng cài Redis bằng `sudo apt update && sudo apt install redis-server`. Launcher không tự cài OS/WSL hoặc sửa dịch vụ hệ thống. WSL forwarding phải hoạt động tới Windows loopback. Redis config yêu cầu bind 127.0.0.1, protected-mode yes, maxmemory 48 MiB, noeviction. Không dùng Redis này cho production.
- RAM trống tối thiểu 2.5 GiB, system drive trống 8 GiB, ổ state trống 2 GiB. Build có thể cần thêm tài nguyên/cache. Ports 8081, 8088, 13308 và 16379 dành cho TV1; không dừng process ngoài phạm vi. Redis phải là distro riêng, không xung đột cổng Windows.
- State mặc định `%LOCALAPPDATA%\ScentStation-TV1-Portable\<repo-hash>`, ngoài repo, NTFS. Có thể chọn `-StateRoot` mới, chưa tồn tại, trên NTFS. Giữ nguyên tham số path và distro cho các lần Start/Test/Stop. Không trỏ vào `D:\ScentStation-TV1-Tooling` hiện hữu hoặc thư mục data/credential khác.

## Lệnh

Mở Windows PowerShell ở repo root:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\RUN-TV1.ps1 -Action Check
```

Nếu chưa đủ prerequisite, cài hoặc chỉ định đường dẫn. `Check` không sinh credential hoặc chạy Core, không kiểm chứng runtime Redis. Nếu sử dụng distro riêng tên Ubuntu-24.04, thêm `-RedisDistro Ubuntu-24.04` vào mọi lệnh.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\RUN-TV1.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File .\RUN-TV1.ps1 -Action Test
powershell -NoProfile -ExecutionPolicy Bypass -File .\RUN-TV1.ps1 -Action Stop
```

Start tự build hai service nếu thiếu JAR; thêm `-Build` nếu muốn build lại đúng source hiện tại. Nếu có JAR sẵn, launcher dùng JAR đó, không xác minh commit tương ứng. Chỉ dùng JAR từ source tin cậy. Test tạo một customer thử nghiệm ngẫu nhiên; không reset database. Stop dừng Core có PID metadata, Redis để chạy nhằm tránh dừng WSL/service không thuộc launcher. Giữ cửa sổ WSL Redis mở nếu launcher vừa tạo process foreground. Nếu Start lỗi, không chạy lặp hoặc xoá state để che lỗi; kiểm tra log và PID. Nếu bootstrap dở, bản này từ chối reset/initialize lại, cần kiểm tra trước khi phục hồi. Trong bước bootstrap mới, root ban đầu chưa có password trong thời gian ngắn, chỉ bind loopback; chạy trên máy dev tin cậy, không production. Nếu lỗi, xác nhận MySQL đã tắt hoặc yêu cầu hỗ trợ, không force-kill.

Ví dụ Check trên máy Phùng (không chạy runtime portable và không ảnh hưởng Core đang chạy):

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\RUN-TV1.ps1 -Action Check -JavaHome 'E:\XD\NV1\Java\jdk-21' -MavenHome 'E:\XD\NV1\apache-maven-3.10.0-bin\apache-maven-3.10.0' -RedisDistro TV1-Redis-Ubuntu
```

Không dùng distro đang phục vụ bản gốc để nghiệm thu portable trên cùng máy. Dùng máy thứ hai hoặc môi trường riêng; port trùng sẽ bị từ chối. Không cần đổi mật khẩu bản gốc trong đợt này.

## Credential

Lần đầu tạo secret ngẫu nhiên, DPAPI CurrentUser, ACL state giới hạn người dùng Windows hiện tại và SYSTEM. BCrypt từ Spring Security crypto trong JAR Identity, qua Java source-file mode, password truyền stdin. MySQL root dành quản trị bootstrap/shutdown, application account chỉ có quyền schema Identity (bao gồm migration). Secret không được in ra, không đưa vào git; DPAPI không portable sang user/máy khác. Secret vẫn có mặt trong memory/env của process khi chạy. Đây là cấu hình dev, không phải secret manager production.

Swagger username `tv1-docs`; nếu cần password cho kiểm thử thủ công, đọc vault cục bộ bằng PowerShell trong phiên riêng, không chia sẻ lên chat/log. Smoke test đọc tự động.

## Nghiệm thu trên máy khác (chưa thực hiện)

1. Check PASS với JDK/MySQL/distro đúng, chưa có state.
2. Start tự sinh vault, bootstrap MySQL và Redis đúng instance, Identity/Gateway UP và 13/13 PASS. Kiểm tra PROCESSLIST có `tv1_identity_app`, không có root connection schema Identity.
3. Stop Core graceful, xác nhận cổng 8081/8088/13308 đóng; Redis có thể còn mở.
4. Start lần nữa dùng vault và datadir cũ, 13/13 PASS; xác nhận customer từ lần đầu vẫn tồn tại.
5. Kiểm tra port conflict từ chối, không chạm process ngoại lai; kiểm tra git diff chỉ có file portable mới. Không cập nhật trạng thái ma trận 33 tiêu chí nếu chưa có bằng chứng mới.

Log: `<StateRoot>\test-logs\tv1-lite-runtime`.

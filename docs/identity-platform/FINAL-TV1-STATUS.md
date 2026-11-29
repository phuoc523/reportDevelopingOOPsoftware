# FINAL TV1 STATUS · Identity & Platform

Ngày kiểm tra 29/11/2026. Nhánh local `cleanup/phung-identity-platform`, checkpoint Java dùng để đóng gói `6b66851b2cfd9216e87e0ad69086d7048429f58d`. Gateway mới đang chạy. Identity mới đang healthy trên live sau migration đã duyệt. Xem [kết quả rollout mới nhất](#cập-nhật-triển-khai-identity-live-ngày-29112026). Các mục trước phần cập nhật ghi lại trạng thái tại checkpoint cũ. [Draft PR #10](https://github.com/phuoc523/reportDevelopingOOPsoftware/pull/10) tiếp tục chờ duyệt.

## File và phạm vi

| Thao tác trong phiên cuối | File | Lý do |
|---|---|---|
| Thêm | `docs/identity-platform/FINAL-TV1-STATUS.md` | Ghi căn cứ triển khai, số đo, blocker và rollback. |
| Sửa | `docs/identity-platform/PHASE-4-COMPATIBILITY-VERIFICATION.md` | Làm rõ image Identity mới cần duyệt migration trước khi chạm schema BE-FE cũ. |

Không có file Java thay đổi trong phiên triển khai. Từ main `327a105` đến checkpoint đã có 40 file thay đổi trong hai module TV1, với 848 dòng thêm và 200 dòng xóa. Dùng `git diff --name-status 327a105 6b66851` để xem danh sách tích lũy. Giải thích thay đổi theo giai đoạn nằm trong [bàn giao cleanup](CLEANUP-HANDOFF.md), [kiểm chứng tương thích](FINAL-VERIFICATION.md) và [đo hiệu năng](PERFORMANCE-VERIFICATION.md). `device-simulator/data/device-state.json` là dữ liệu local chưa theo dõi đã có trước phiên này.

## Source và tương thích

- Identity giữ đăng ký, đăng nhập, thu hồi JWT, duyệt nhân viên, quyền và tenant isolation. Các API tìm kiếm tài khoản và Audit Log phân trang riêng để giữ hợp đồng của API danh sách cũ. Redis hỗ trợ giới hạn đăng nhập và cache hồ sơ tenant. Batch đọc collection tài khoản và hợp quyền đã được đo riêng.
- Gateway giữ routing, cổng và CORS. Giới hạn lưu lượng theo nhóm, request ID, access log và lỗi có cấu trúc đã được triển khai từ source TV1. Các thành viên tiếp tục dùng backend, frontend và biến môi trường hiện có.
- Source hai module đã chạy 83 ca trên mỗi snapshot sạch của main và BE-FE, bao gồm Redis Testcontainers. Trước đó hai snapshot đạt 46 kiểm tra HTTP với MySQL và Redis test trên mỗi nhánh. Đây là bằng chứng lịch sử, không phải một lượt hồi quy mới trong phiên triển khai. Chi tiết và giới hạn ở [báo cáo hiệu năng](PERFORMANCE-VERIFICATION.md) và [báo cáo snapshot](FINAL-VERIFICATION.md).
- Không ghép source thủ công cho các thành viên. Trên môi trường đã có schema phù hợp, quy trình vẫn là đồng bộ nhánh đã được duyệt rồi build và chạy bằng lệnh cũ. Việc pull-and-run toàn TV1 chưa xác nhận được trên database BE-FE thiếu cột.

## Triển khai và xác minh thực tế

Máy có khoảng 11,8 GiB RAM hệ điều hành nhìn thấy, còn trống khoảng 1,0 GiB lúc preflight. Docker có khoảng 3,83 GiB RAM và giới hạn Gateway 512 MiB. Ổ C còn khoảng 5,56 GiB, ổ E khoảng 258,91 GiB. Mình đóng gói Gateway tuần tự từ `git archive` trên E bằng Java 21 và Maven. Cache Maven ổ E được bổ sung những artifact đã có trong POM nhưng còn thiếu. Không cần cài runtime riêng hoặc dừng thành phần nhóm.

Image Gateway cập nhật đúng container hiện có, giữ nguyên config hash Compose `396ea22e04ab60ae5e573bc5ad8c1e8b0d1fe332600832faaa7588a5cd43ef1b`. Image kế thừa runtime Java hiện hành và thay JAR build từ checkpoint. Đối chiếu cả image ID, nhãn revision và checksum JAR ngay trong container đang chạy.

| Bằng chứng | Giá trị |
|---|---|
| Gateway image đang chạy | `sha256:d39b3c449c8d084f662aeb3b2162ec2dfd1de386e6fa27374a964f4560d9d2e6` |
| SHA-256 của `/app/app.jar` | `a0c71d8bf25c334e415d3c5e19ec7f51fdd7056555dc347f3fa4e9bf60c3753e` |
| Gateway container | `638f048f1522` |
| Identity giữ nguyên container và image | `010de153350d` / `sha256:9a2125f0815f…` |
| Rollback image đã giữ | `scentstation-local-api-gateway:tv1-rollback-30ab946d3f22` |

`/actuator/health` của Gateway báo `UP`, request metric có mặt ở Prometheus. GET tài khoản platform thiếu token trả 401. POST introspection vào cổng công khai trả 404. Admin Web thực tế tại `127.0.0.1:7514` và Kiosk Web tại `127.0.0.1:7515` đều trả 200 cho trang gốc, `/src/main.tsx` và health qua proxy. Dùng server Vite đã cài cho Admin trên cổng cũ. Không gửi POST đăng nhập lên database live trong phiên này vì luồng login ghi audit. Chứng cứ đăng nhập có JWT và quyền quản trị trên bản sao cô lập nằm trong [kiểm chứng Phase 4.1](PHASE-4-COMPATIBILITY-VERIFICATION.md).

Lượt triển khai đầu đã xác minh đúng image và khớp các phản hồi nhưng rollback vì script PowerShell đọc sai mảng JSON. Gateway cũ trở lại healthy. Sau khi sửa bộ so sánh và kiểm tra lại trên dữ liệu đã thu, lượt triển khai thứ hai giữ image mới sau smoke.

## Đo trước và sau trên stack hiện tại

Cùng một lượt warm-up và tám request tuần tự cho mỗi route. Các ô thời gian là trung bình / P95, tính bằng ms. Đây là phép smoke nhỏ, phù hợp phát hiện khác biệt hành vi. Số liệu độ trễ không đủ để kết luận tăng tốc trên máy live.

| Route | HTTP trước và sau | Trước, ms | Sau, ms |
|---|---:|---:|---:|
| GET `/actuator/health` | 200 × 8 mỗi lượt | 10,26 / 13,14 | 14,20 / 22,41 |
| GET `/api/auth/health` | 200 × 8 mỗi lượt | 14,74 / 21,78 | 17,53 / 22,86 |
| GET `/api/auth/tenants` | 401 × 8 mỗi lượt | 13,33 / 18,64 | 21,11 / 53,49 |
| GET `/api/auth/me` thiếu token | 401 × 8 mỗi lượt | 14,82 / 20,72 | 67,41 / 261,28 |
| GET `/api/v1/orders` thiếu token | 401 × 8 mỗi lượt | 19,14 / 25,91 | 43,06 / 83,51 |
| OPTIONS `/api/platform/users` | 200 × 8 mỗi lượt | 6,09 / 12,96 | 33,26 / 62,64 |

Mỗi lượt có 48 request. Có 16 phản hồi 401 đúng kỳ vọng bảo mật, 8 phản hồi 401 tồn tại ở route public tenants, 0 phản hồi 5xx, 0 lỗi kết nối và 0 sai khác status so với baseline. Request ID hiện diện trên cả 32 request định tuyến và CORS đúng origin trên cả 8 preflight mỗi lượt. Tỷ lệ lỗi chức năng do route public tenants là 8/48 ở cả hai lượt. Mẫu CPU/RAM sau mỗi lượt từ `docker stats --no-stream` là Gateway 0,22% / 223,6 MiB trước và 0,20% / 210,4 MiB sau. Identity cũ lần lượt là 0,20% / 208,2 MiB và 0,18% / 207,3 MiB.

## Blocker và lỗi baseline

- SELECT vào `information_schema.columns` trên MySQL live xác nhận `users.pending_approval` chưa tồn tại. Image Identity mới có mapping cột này. Bản sao BE-FE đã tái hiện lỗi ở chế độ `validate`; thử nghiệm thêm cột chỉ diễn ra trên bản sao cô lập. Việc khởi động với `ddl-auto: update` trên stack live có thể đổi schema và cần phê duyệt.
- Phương án trình duyệt là sao lưu và kiểm tra bản sao, rồi duyệt riêng thay đổi tương thích `pending_approval BIT(1) NOT NULL DEFAULT 0`. Giá trị mặc định giữ trạng thái tài khoản cũ, không seed lại dữ liệu. Khi schema freeze, chỉ triển khai Gateway và giữ Identity đang chạy.
- Kiosk 9101 trả `OFFLINE` trong SELECT chỉ đọc. Ở cả `main` và `BE-FE-full-services`, `CommandProcessor.java:145` gửi `weightGrams`, còn Machine Service yêu cầu số `remainingPercent` theo hợp đồng từ `4a574f1`. Lỗi được ghi nhận và nằm ngoài TV1. Không gửi MQTT, không kích hoạt thanh toán/xịt và không chỉnh simulator, firmware hay dữ liệu thiết bị.
- Các ca lỗi baseline khác của Catalog, Machine, Reporting và Admin Web được ghi trong [báo cáo snapshot](FINAL-VERIFICATION.md).

## Chạy và rollback

Sau khi được duyệt tích hợp, đồng bộ nhánh bằng `git pull --ff-only` rồi build lại bằng quy trình Compose hiện có. Nếu chỉ cập nhật Gateway, lệnh có phạm vi đúng service:

```powershell
docker compose up -d --build --no-deps api-gateway
```

Rollback local về image đã xác thực:

```powershell
docker image tag scentstation-local-api-gateway:tv1-rollback-30ab946d3f22 scentstation-local-api-gateway:latest
docker compose up -d --no-deps --no-build --pull never --force-recreate --wait --wait-timeout 125 api-gateway
```

HEAD GitHub lúc bàn giao là `327a105` ở main, `38e4e90` ở BE-FE và `f8000fa` ở nhánh cleanup remote. Các commit local và Draft PR chờ phê duyệt push. Không merge vào nhánh chung.

## Cập nhật triển khai Identity live ngày 29/11/2026

Identity từ `ea8631f` đang healthy. Bản build dùng source từ Git archive và xác minh SHA-256 của JAR trong container. Gateway, Device Simulator và các container Compose khác giữ nguyên ID suốt lần triển khai.

- Image Identity live: `sha256:95fad1c17ddd493492504307a2257e33806db025233568d52909a8328c659225`.
- SHA-256 JAR: `7ebfc6551fdc7d7f480a336282e2cb089cfc76237244349753f1743f2a9d8352`.
- Backup trước migration: `E:\Doan\temp\tv1-identity-backup-20261129-120057`. Dump 23.618 byte, SHA-256 `6904bfd3a5c47153b203b2b93b205947342a689f6446886fa87e994aa4c389ae`. Đã kiểm tra lại checksum trước lần triển khai thứ hai.
- MySQL có thêm `users.pending_approval BIT(1) NOT NULL DEFAULT 0`. Trước khi áp dụng, đã đối chiếu 12 tài khoản hiện có và không phát hiện yêu cầu phê duyệt đang mở. Sau migration, cả 12 có giá trị 0. Dấu vân tay dữ liệu tài khoản, vai trò, quyền và phạm vi cùng metadata các cột cũ trùng bản chụp trước.
- Lần đầu đã rollback riêng Identity khi smoke vượt hạn mức Gateway và nhận 429. Cột bổ sung được giữ lại. Sau khi hết cửa sổ hạn mức, lượt triển khai với bốn mẫu cho mỗi tuyến giữ image mới. Không đổi cấu hình Gateway hay Redis.

| Tuyến qua Gateway | HTTP trước → sau | Trung bình trước → sau (ms) | P95 trước → sau (ms) |
|---|---|---:|---:|
| `/actuator/health` | 200 → 200 | 21,18 → 9,04 | 55,80 → 10,42 |
| `/api/auth/health` | 200 → 200 | 56,02 → 19,46 | 97,74 → 37,80 |
| `/api/auth/tenants` | 401 → 200 | 59,96 → 24,12 | 88,04 → 30,77 |
| `/api/auth/me` | 401 → 401 | 56,93 → 11,36 | 107,93 → 11,97 |
| `/api/platform/users` | 401 → 401 | 47,31 → 13,10 | 54,34 → 14,98 |

Mỗi lượt có một request khởi động cho mỗi tuyến và bốn mẫu đo tuần tự. Cả hai lượt có 0 phản hồi 5xx. Một mẫu Docker stats mỗi lượt cho RAM 287,5 → 284,8 MiB trên giới hạn 512 MiB và CPU 0,37% → 0,30%. Mẫu nhỏ và mã HTTP của API tenant thay đổi, nên chưa đủ để kết luận hiệu năng cải thiện.

Live trả đúng ba tenant, đăng nhập sai trả 401, Admin Web và Kiosk Web trả 200 ở trang gốc và tuyến health proxy. Đăng nhập thành công, JWT, quyền quản trị và logout đã kiểm tra với tài khoản thử trên MySQL/Redis cô lập từ cùng source. Các ca xác thực thành công bằng tài khoản live đã được xác minh ở mục nghiệm thu bên dưới. Các thao tác nghiệp vụ trên web chưa được kiểm tra trong lượt này. Lỗi telemetry của Kiosk 9101 đã có từ trước.

Sau khi commit được đưa vào nhánh nhóm đã duyệt, thành viên pull và chạy lại quy trình cũ, build lại image Identity nếu quy trình hiện tại yêu cầu. Đã kiểm tra startup tự bổ sung cột trên bản sao database cũ và bootstrap/restart trên database mới bằng cấu hình mặc định dự án. Database cũ có hồ sơ phê duyệt chưa giải quyết sẽ dừng để bảo toàn quyền truy cập, cần rà soát hồ sơ trước khi chạy tiếp. Xem [điều kiện migration](PENDING-APPROVAL-MIGRATION.md).

Image rollback cục bộ còn ở `scentstation-local-identity-service:tv1-rollback-9a2125f0815f`. Khi cần rollback, dừng riêng Identity. Chỉ chạy lại image cũ sau khi kiểm tra không có tài khoản đang hoạt động, chưa khóa và chờ duyệt. Gắn tag `scentstation-local-identity-service:latest` cho image rollback rồi chạy `docker compose up -d --no-deps --no-build --pull never --force-recreate --wait identity-service`. Giữ cột bổ sung và dữ liệu. Nếu có tài khoản ở trạng thái trên, giữ Identity dừng để tránh bỏ qua kiểm soát phê duyệt.

Chỉ bổ sung báo cáo này trong lượt triển khai. Nhánh local chưa push hoặc merge. PR #10 vẫn Draft.

## Nghiệm thu xác thực live ngày 29/11/2026

Smoke qua Gateway với hai tài khoản hiện có. JWT của mỗi tài khoản trả đúng định danh từ phiên đăng nhập khi gọi `/api/auth/me`.

| Kiểm tra | Admin | Limited |
|---|---:|---:|
| Đăng nhập `POST /api/auth/login` | 200 | 200 |
| JWT `GET /api/auth/me` | 200 | 200 |
| Quyền `GET /api/platform/users/search?page=0&size=1` | 200 | 403 |
| `POST /api/auth/logout` | 204 | 204 |
| Dùng lại JWT đã logout trên `GET /api/auth/me` | 401 | 401 |

Audit Log MySQL khớp hai lượt HTTP theo thời điểm và theo tài khoản. Giờ địa phương UTC+7. Admin ghi `LOGIN / SUCCESS` lúc 12:38:39 và `LOGOUT / SUCCESS` lúc 12:38:41. Limited ghi `LOGIN / SUCCESS` lúc 12:39:59 và `LOGOUT / SUCCESS` lúc 12:40:00.

Lệnh cũ `docker compose up -d --build` đã kiểm tra với `docker compose --dry-run up -d --build`. Lần kiểm tra này không chạy lại toàn bộ stack live hoặc toàn bộ hồi quy. Căn cứ chạy thực tế là Identity live và các lần khởi động bằng cấu hình mặc định trên MySQL cũ và mới đã ghi ở trên.

`git diff --check origin/main...HEAD` sạch. Toàn bộ phần thay đổi của nhánh so với `main` thuộc Identity, Gateway và tài liệu, script TV1. Chênh lệch frontend, Compose và service khác khi đối chiếu `BE-FE-full-services` có sẵn trong lịch sử `main`. Lượt nghiệm thu chỉ cập nhật báo cáo. Chờ duyệt push nhánh `cleanup/phung-identity-platform` vào Draft PR #10. Chưa push hoặc merge.

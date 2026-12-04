# Phương án migration pending_approval

Phạm vi gồm Identity Service và một cột trên bảng `users`. Việc triển khai vào MySQL live chờ phê duyệt riêng. Gateway và các service thành viên tiếp tục chạy.

## Bản sao lưu và dữ liệu cũ

Ngày 29/11/2026, truy vấn MySQL live chỉ đọc xác nhận `users.pending_approval` chưa tồn tại. Có 12 tài khoản hoạt động, không bị khóa. Không có audit event yêu cầu, duyệt hoặc từ chối nhân viên, và không có yêu cầu còn mở. Schema cũ không lưu cờ duyệt. Kết luận dùng mặc định 0 dựa trên trạng thái tài khoản và audit quan sát được, thay vì suy luận có một cờ duyệt cũ.

Bản dump nhất quán `mysqldump --single-transaction` nằm ngoài Git tại `E:\Doan\temp\tv1-identity-backup-20261129-114649\identity.sql`. Thư mục hạn chế quyền kế thừa bằng ACL Windows. Dump dài 23.528 byte, SHA-256 `2fa6143892c3bbc43d35fa75f7ad8654daf18800f475facfdd58dc9e261f46ac`. Bản dump đã được phục hồi để kiểm chứng. Tài khoản ứng dụng hiện có quyền trên schema Identity theo `SHOW GRANTS`. Không có thay đổi quyền.

## Hành vi pull-and-run

- Với schema cũ có bảng `users` và thiếu cột, Identity dùng khóa migration của MySQL, kiểm tra lại cột và kiểm tra audit còn yêu cầu chưa xử lý. Nếu đủ điều kiện, lệnh DDL duy nhất là `ALTER TABLE users ADD COLUMN pending_approval BIT(1) NOT NULL DEFAULT 0`.
- Với schema đã có cột, không chạy DDL migration và không ghi đè giá trị hiện có. Hibernate chuyển từ update sang validate cho schema đã có dữ liệu, nên drift khác chặn khởi động thay vì tự sửa. Quy trình này giữ cấu hình và lệnh chạy hiện có.
- Với schema trống, Hibernate khởi tạo theo cơ chế hiện hành. Nếu schema có bảng nhưng thiếu `users`, ứng dụng dừng để tránh tự dựng schema trên database có dữ liệu một phần. Các chế độ Hibernate được đặt rõ khác update, ví dụ validate, giữ nguyên hành vi.
- Migration không yêu cầu dependency, cấu hình, biến môi trường hoặc câu SQL thủ công từ thành viên dùng stack hiện hành.

## Kết quả trên MySQL và Redis cô lập

| Ca kiểm tra | Kết quả thực tế |
|---|---|
| Phục hồi dump cũ trước migration | 12 tài khoản, cột chưa có, checksum dump đúng. |
| Startup với quyền ứng dụng, schema cũ | Identity lên HTTP 200, route public tenants trả 3 mục. Cột mới là `BIT(1) NOT NULL DEFAULT 0`. |
| So sánh trước và sau | 12/12 hàng có cùng hash của toàn bộ trường cũ. Cả 12 cờ mới bằng 0. Các cột cũ, DDL và dữ liệu của các bảng khác khớp. |
| Khởi động lại schema đã nâng cấp | HTTP 200. Đối chiếu schema và dữ liệu không phát sinh thay đổi. |
| Schema trống và khởi động lại | HTTP 200 ở cả hai lần. Sáu kiểm tra với tài khoản giả xác minh đăng nhập, JWT, role, API platform, introspection và thu hồi khi logout. |
| Test Java có phạm vi migration | 5 đạt, 0 lỗi, 0 bỏ qua. Bao gồm chế độ validate, schema trống, giữ cột đã có, DDL bổ sung và chặn yêu cầu duyệt còn mở. |

Sau khi dọn các container test, kiểm tra live lại xác nhận cột vẫn vắng mặt và số tài khoản vẫn là 12. Hai container Identity và Gateway vẫn là các container trước khi kiểm thử, đều healthy.

Số đo khởi động trong fixture lần lượt là 13,571 s khi nâng cấp schema cũ, 14,675 s khi khởi động lại, 13,805 s khi bootstrap schema trống và 13,454 s khi khởi động lại schema mới. Đây là các trạng thái khởi động khác nhau. Chưa có phép đo live trước và sau tương đương cho Identity mới.

## Phê duyệt và triển khai

Phạm vi cần duyệt là thêm riêng `users.pending_approval` bằng lần khởi động Identity đã kiểm chứng, sau đó smoke login có ghi audit. Trước thao tác live, kiểm tra lại audit và trạng thái các tài khoản, sao lưu lần cuối và giữ tag image Identity đang chạy để rollback. Nếu dữ liệu đã thay đổi hoặc có yêu cầu chưa xử lý thì dừng để đối chiếu.

Sau khi được duyệt, cập nhật riêng Identity bằng quy trình Compose hiện có, với `docker compose up -d --build --no-deps identity-service`. Xác minh cột, health, JWT, RBAC, tenant isolation và giao tiếp qua Gateway hiện tại. So sánh hiệu năng bằng cùng route, nhóm tài khoản, warm-up và tải trước/sau.

Nếu cần rollback, tag lại image Identity cũ và thay riêng container Identity. Giữ cột bổ sung cùng mọi trạng thái đã ghi vào cột đó. Việc khôi phục toàn bộ dump sẽ cần quyết định riêng vì có thể làm mất dữ liệu phát sinh sau backup.

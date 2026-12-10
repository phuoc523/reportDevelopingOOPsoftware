# I07 · Bàn giao Machine Service

**Trạng thái BLOCKED.** Đối chứng baseline `2b95c96` và test live trên môi trường cô lập đều tái hiện lỗi. Phạm vi sửa đề xuất thuộc Machine Service.

| Tình huống của kỹ thuật viên trên API chi tiết máy | Mong đợi | Thực tế |
|---|---:|---:|
| Máy được phân công, đúng location và tenant | 200 | 200 |
| Cùng tenant và location, chưa được phân công máy | 403 | 200 |
| Máy khác, cùng location | 403 | 403 |
| Sai location | 403 | 403 |
| Sai tenant | 403 | 403 |

[MachineAuthorization.requireMachineScope](../../services/machine-service/src/main/java/com/scentstation/security/MachineAuthorization.java#L130) áp dụng membership khi `machineIds` khác rỗng. Khi tập rỗng, kỹ thuật viên vượt qua bước kiểm tra máy nếu các điều kiện tenant/location còn lại hợp lệ. Helper được dùng trong quy trình truy cập máy, lọc danh sách và kiểm tra phạm vi alert, nên cần đánh giá các caller này cùng endpoint chi tiết đã tái hiện.

Đề xuất đưa kiểm tra fail-closed cho kỹ thuật viên thuần vào helper chung, áp dụng cả khi rỗng hoặc thiếu ID đích. Đối chiếu điều kiện loại trừ role quản lý với Identity AccessPolicy trước khi triển khai để tránh thay đổi quyền vai trò kết hợp. Chạy lại `MachineSecurityIntegrationTest.technicianUnassignedMachineIsBlocked`, năm tình huống trong bảng, và một ca nhiều role. Cập nhật I07 sau khi fix được nhóm Machine xác nhận và kiểm thử.

[Ma trận TV1](STRICT-33-REQUIREMENTS.md) · [Bằng chứng bảo mật](SECURITY-TEST-REPORT.md)

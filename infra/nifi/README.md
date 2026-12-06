# Apache NiFi - Payment Reporting

Đây là luồng đồng bộ chính thức cho dữ liệu thanh toán:

```text
order_db.reporting_payment_projection
    -> Apache NiFi (incremental theo updated_at)
    -> scentstation_reporting.transactions (UPSERT theo reference)
```

Kafka vẫn được dùng cho `machine-alert.v1` và `dispense-events.v1`, nhưng không
còn nằm trên đường Payment -> Reporting. Payment transactional outbox và
`payment-events.v1` đã được loại bỏ.

## Khởi động

Khởi động ít nhất `order-db`, `reporting-db`, `order-service` và
`reporting-service` từ compose chính trước. Sau đó:

```powershell
Copy-Item infra/nifi/.env.example infra/nifi/.env
# Đổi NIFI_PASSWORD trong infra/nifi/.env trước lần chạy đầu tiên.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File infra/nifi/start.ps1
```

`start.ps1` chờ NiFi healthy rồi tự gọi
`provision-payment-reporting.ps1`. Script provision tạo idempotent Process Group
`ScentStation-Payment-Reporting` gồm:

- `Extract-Incremental-Payment-Data`: đọc view nguồn, watermark `updated_at`,
  lịch mặc định 3 phút;
- `Load-Transaction-Data`: ghi `UPSERT` vào `transactions`, khóa cập nhật
  `reference`;
- `Save-ETL-Errors`: lưu FlowFile lỗi trong NiFi state volume.

Muốn chạy provision riêng hoặc đổi lịch:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass `
  -File infra/nifi/provision-payment-reporting.ps1 `
  -Schedule "3 min"
```

## Bảo mật và khả năng tái tạo

- Không commit `infra/nifi/.env`.
- Mật khẩu database được NiFi đọc từ environment variables; flow chỉ lưu biểu
  thức `${NIFI_ORDER_DB_PASSWORD}` và `${NIFI_REPORTING_DB_PASSWORD}`.
- Không dùng và không commit `nifi-conf-backup/`. Runtime flow, state và queue
  nằm trong Docker volumes; script provision là nguồn cấu hình có thể tái tạo
  cho thành viên khác.
- Cổng NiFi chỉ bind `127.0.0.1:8443`.

## Kiểm tra nhanh

```sql
-- order_db
SELECT COUNT(*) FROM reporting_payment_projection;

-- scentstation_reporting
SELECT COUNT(*) FROM transactions;
SELECT reference, COUNT(*)
FROM transactions
GROUP BY reference
HAVING COUNT(*) > 1;
```

Hai bảng phải có cùng tập `reference`; truy vấn duplicate phải trả rỗng. Sai lệch
được điều tra qua NiFi queue, bulletin và thư mục lỗi trong `nifi_state` volume.

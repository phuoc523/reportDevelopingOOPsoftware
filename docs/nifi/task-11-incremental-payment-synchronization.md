# OOP-219 — Incremental Payment Synchronization

## 1. Tổng quan

Task OOP-219 hoàn thiện phần source code cần thiết để Apache NiFi đồng bộ các Payment mới hoặc thay đổi từ `order_db.payments` sang `scentstation_reporting.transactions` bằng cơ chế incremental.

Phạm vi implementation tập trung vào:

- migration/schema của bảng `payments`;
- entity và transaction cập nhật `Payment`;
- loại bỏ Payment outbox/producer ở Order Service;
- tài liệu và kiểm thử.

Không thay đổi API Gateway, Identity, Catalog, Machine, Operation, Notification, Frontend/Kiosk, Docker Compose, hoặc cấu hình NiFi runtime.

## 2. Kiến trúc

```text
Order Database (order_db.payments)
        |
        v
Apache NiFi
- Extract-Incremental-Payment-Data
- QueryDatabaseTableRecord
- Maximum-value Columns: updated_at
- Scheduling Period: 5 min
- Concurrent Tasks: 1
- UPSERT theo reference
        |
        v
Reporting Database (scentstation_reporting.transactions)
```

Apache NiFi chịu trách nhiệm đồng bộ dữ liệu Payment sang Reporting. Kafka được giữ cho Notification và các luồng event khác. Chỉ bỏ các thành phần chuyên dùng cho Payment → Reporting; không xóa Kafka infrastructure hoặc Notification consumer/producer.

## 3. Hiện trạng trước khi sửa

- Database local đã có `payments.updated_at`, nhưng source schema chưa khai báo cột này.
- `Payment` entity chưa ánh xạ `updated_at`.
- `PaymentJpaAdapter` vẫn tạo `PaymentEventOutbox` trong cùng transaction và có publisher gửi sang topic `payment-events.v1`.
- Reporting Service đã không còn Payment Kafka Consumer trong thay đổi Task 10.
- Luồng NiFi hiện có đã dùng `QueryDatabaseTableRecord`, `updated_at` và UPSERT theo `reference`, nhưng phần source chưa có migration tự động và outbox Payment vẫn còn trong Order Service.

## 4. Các thay đổi đã thực hiện

### Database migration

Đường dẫn:

- `services/order-service/database/schema.sql`

Schema đã bổ sung:

```sql
updated_at DATETIME(6) NOT NULL
DEFAULT CURRENT_TIMESTAMP(6)
ON UPDATE CURRENT_TIMESTAMP(6)
```

Migration idempotent kiểm tra `information_schema.columns` trước khi `ALTER TABLE`. Migration này không tạo lại cột nếu cột đã tồn tại.

```sql
SET @payment_updated_at_exists = (
    SELECT COUNT(*)
    FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'payments'
      AND column_name = 'updated_at'
);
SET @payment_updated_at_migration = IF(
    @payment_updated_at_exists = 0,
    'ALTER TABLE payments ADD COLUMN updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6)',
    'SELECT 1'
);
PREPARE payment_updated_at_statement FROM @payment_updated_at_migration;
EXECUTE payment_updated_at_statement;
DEALLOCATE PREPARE payment_updated_at_statement;
```

### Payment Entity

Đường dẫn:

- `services/order-service/src/main/java/com/scentstation/order/entity/Payment.java`

Entity thêm:

```java
@Column(name = "updated_at", nullable = false, updatable = false)
private LocalDateTime updatedAt;
```

`@PrePersist` chỉ khởi tạo giá trị ban đầu để H2 và các JPA test cũng có giá trị hợp lệ. Việc cập nhật sau thay đổi Payment dựa vào MySQL `ON UPDATE CURRENT_TIMESTAMP(6)`, không có logic Java cập nhật timestamp dư thừa.

### Transaction

Các service Payment hiện dùng `@Transactional` cho callback/simulate. Payment và timestamp được ghi trong transaction JPA giống các thay đổi field khác. Nếu transaction rollback, cả Payment và timestamp sẽ rollback cùng database transaction.

MySQL `ON UPDATE` chỉ thay đổi timestamp khi SQL update xảy ra. Trạng thái PENDING → PAID, PENDING → FAILED và PENDING → EXPIRED đều là cập nhật Entity được lưu qua `PaymentJpaAdapter.save(...)`.

### Loại bỏ Payment Outbox

Các file sau đã được xóa vì chỉ phục vụ Payment → Reporting qua Kafka:

- `services/order-service/src/main/java/com/scentstation/order/entity/PaymentEventOutbox.java`
- `services/order-service/src/main/java/com/scentstation/order/repository/jpa/PaymentEventOutboxRepository.java`
- `services/order-service/src/main/java/com/scentstation/order/event/PaymentEventOutboxPublisher.java`
- `services/order-service/src/main/java/com/scentstation/order/event/PaymentChangedEvent.java`

Đường dẫn sau đã loại bỏ dependency/logic writer Payment:

- `PaymentJpaAdapter.java`
- `OrderOutboxMetrics.java`
- `JpaRepositoryIntegrationTest.java`
- `application.yml`
- `database/schema.sql`

`payment_event_outbox` không còn được tạo mới trong source schema. Không gọi `DROP TABLE` để tránh làm hỏng dữ liệu hoặc ngoài phạm vi migration runtime; nếu bảng cũ tồn tại trong environment, không còn code nào đọc hoặc ghi bảng đó.

Các thành phần Kafka/Outbox không liên quan được giữ lại:

- Kafka dependency của Order Service;
- Dispense Outbox và Dispense Kafka Publisher;
- Notification Kafka Consumer/Producer;
- machine alert và notification infrastructure.

## 5. Incremental Synchronization

`Extract-Incremental-Payment-Data` sử dụng `QueryDatabaseTableRecord` với `Maximum-value Columns = updated_at`. Scheduling của flow đã ghi nhận là 5 phút và Concurrent Tasks là 1 trong persisted flow export.

Do không thay đổi `infra/nifi` hoặc flow runtime, code này không tự Clear State hoặc ghi lại watermark. Một lần restart không tự xóa NiFi State nếu state repository hiện có được mount/persist.

Giới hạn tránh bỏ sót dữ liệu:

- độ chính xác microseconds của `updated_at`;
- cùng một `updated_at` có thể xuất hiện trên nhiều record;
- NiFi phải commit State sau khi FlowFile hoàn thành toàn bộ luồng ghi.
- không xóa State hoặc tăng watermark thủ công.

Nếu phát hiện watermark mất hoặc timestamp trùng nhau trong vận hành, cần backfill/initial load có kiểm soát thay vì Clear State theo cách làm thử nghiệm.

## 6. Recovery và UPSERT

Recovery dựa trên persisted NiFi State của `QueryDatabaseTableRecord` và Maximum-value Columns:

- Payment được tạo trong thời gian NiFi dừng có `updated_at` mới và được lấy lại.
- Payment được cập nhật trong thời gian dừng cũng được lấy lại.
- `PutDatabaseRecord` dùng `UPSERT` với Update Key `reference`.
- dữ liệu mới tạo dòng mới.
- dữ liệu cũ cập nhật dòng cùng reference.
- không dùng reference trùng để tạo thêm bản ghi.

Cơ chế State, queue/processor Running và restart recovery chỉ có thể xác nhận bằng NiFi UI/API hoặc test live với credential.

## 7. Kiểm thử

### Unit/Integration Test — Order Service

Lệnh:

```powershell
cd services/order-service
mvn test
```

Kết quả:

- 70 test;
- 0 failure;
- 0 error;
- 2 skipped;
- BUILD SUCCESS.

Test tập trung repository:

```powershell
mvn '-Dtest=JpaRepositoryIntegrationTest' test
```

Kết quả: 6 test, 0 failure, 0 error.

Test mới xác nhận Payment có `updated_at` sau insert và giữ trạng thái/`paid_at` hợp lệ sau chuyển sang PAID.

### Reporting Service

Lệnh:

```powershell
cd services/reporting-service
mvn '-DargLine=-Dnet.bytebuddy.experimental=true' test
```

Kết quả:

- 200 test;
- 0 failure;
- 0 error;
- 9 skipped;
- BUILD SUCCESS.

Ba test MySQL opt-in được skip vì env MySQL integration không được cung cấp trong lần chạy này.

## 8. Kiểm tra SQL

Kiểm tra cột:

```sql
SHOW COLUMNS FROM payments LIKE 'updated_at';
```

Kiểm tra timestamp khi Payment đổi trạng thái:

```sql
SELECT reference, status, amount, updated_at
FROM payments
WHERE reference = 'OOP219-TEST';
```

Kiểm tra migration/trùng bản ghi:

```sql
SELECT reference, COUNT(*) AS row_count
FROM payments
GROUP BY reference
HAVING COUNT(*) > 1;
```

Đối chiếu source/target:

```sql
-- Order DB
SELECT p.reference, p.order_id, o.tenant_id, o.machine_id, o.slot_id,
       oi.product_id, p.amount, p.currency, p.status,
       p.created_at, p.paid_at, p.updated_at
FROM payments p
JOIN orders o ON o.id = p.order_id
LEFT JOIN order_items oi ON oi.order_id = o.id
WHERE p.reference = 'OOP219-TEST';
```

```sql
-- Reporting DB
SELECT reference, order_id, tenant_id, machine_id, slot_id,
       product_id, amount, currency, status, created_at, paid_at
FROM transactions
WHERE reference = 'OOP219-TEST';

SELECT COUNT(*) AS row_count
FROM transactions
WHERE reference = 'OOP219-TEST';
```

## 9. File đã tạo

| File | Mục đích |
|---|---|
| `docs/nifi/task-11-incremental-payment-synchronization/IMPLEMENTATION.md` | Tài liệu implementation OOP-219 |

## 10. File đã sửa

| File | Thay đổi |
|---|---|
| `services/order-service/database/schema.sql` | Thêm migration/cột `payments.updated_at`; không tạo lại Payment outbox |
| `services/order-service/src/main/java/com/scentstation/order/entity/Payment.java` | Mapping `updated_at` và getter |
| `services/order-service/src/main/java/com/scentstation/order/repository/jpa/PaymentJpaAdapter.java` | Loại bỏ tạo/ghi Payment outbox |
| `services/order-service/src/main/java/com/scentstation/order/event/OrderOutboxMetrics.java` | Loại bỏ gauge Payment, giữ gauge Dispense |
| `services/order-service/src/main/resources/application.yml` | Loại bỏ cấu hình payment topic khỏi Order event config |
| `services/order-service/src/test/java/com/scentstation/order/repository/JpaRepositoryIntegrationTest.java` | Cập nhật test Payment/Outbox và test `updated_at` |

## 11. File đã xóa

| File | Lý do |
|---|---|
| `PaymentEventOutbox.java` | Chỉ phục vụ Payment → Reporting |
| `PaymentEventOutboxRepository.java` | Repository chỉ phục vụ Payment outbox |
| `PaymentEventOutboxPublisher.java` | Publisher Payment → Kafka; NiFi thay thế luồng này |
| `PaymentChangedEvent.java` | DTO producer Payment chỉ phục vụ luồng reporting cũ |

## 12. Bảng đối chiếu yêu cầu

| Yêu cầu | Trạng thái | Kết quả |
|---|---|---|
| Migration tạo `updated_at` khi clone mới | COMPLETED | Idempotent block trong schema.sql |
| NOT NULL + DEFAULT + ON UPDATE | COMPLETED | Khai báo trong schema.sql |
| Payment Entity mapping | COMPLETED | `@Column(name="updated_at")` |
| Timestamp không cập nhật bằng logic dư thừa | COMPLETED | Java chỉ khởi tạo insert; MySQL ON UPDATE xử lý thay đổi |
| Payment và timestamp cùng transaction | COMPLETED | JPA save và transaction hiện có |
| Incremental theo `updated_at` | COMPLETED trong source/config | Flow export hiện có maximum-value column |
| Scheduling 5 min / Concurrent 1 | PARTIALLY COMPLETED | Có trong persisted flow; chưa xác nhận runtime UI/API |
| Recovery/backfill | PARTIALLY COMPLETED | State/API/restart cần xác nhận runtime |
| UPSERT theo `reference` | COMPLETED trong source/config | Flow export và Reporting repository hỗ trợ |
| Loại bỏ Payment Kafka/Outbox | COMPLETED trong source | Không còn class/repo/writer Payment; Kafka Notification giữ nguyên |
| Test source code | COMPLETED | Order 70 tests; Reporting 200 tests |
| Manual MySQL/NiFi UI | NOT COMPLETED | Cần credential và thao tác live |

## 13. Hướng dẫn vận hành

1. Khởi động NiFi và Verify Controller Services.
2. Start Process Group `ScentStation-ETL-Sync`.
3. Xác nhận `Extract-Incremental-Payment-Data`, `Transform-Payment-Data`, `Load-Transaction-Data` đang Running.
4. Tạo/cập nhật một Payment PENDING.
5. Chờ chu kỳ 5 phút.
6. Kiểm tra một dòng Reporting với cùng `reference`.
7. Cập nhật amount/status rồi chờ chu kỳ kế tiếp.
8. Xác nhận vẫn chỉ có một dòng `transactions`.
9. Kiểm tra queue và failure relationship tới `Save-ETL-Errors`.
10. Restart NiFi container/service và xác nhận State/Processor tiếp tục không bỏ sót Payment.

## 14. Công việc còn lại

- Xác nhận trực tiếp Processor/Group/Controller Service đang Running/Enabled sau restart.
- Quan sát ít nhất hai chu kỳ incremental 5 phút bằng NiFi UI/API.
- Kiểm tra recovery bằng test ngắt NiFi giữa hai chu kỳ.
- Kiểm tra retry/failure/backfill live.
- Chụp ảnh bằng chứng NiFi.
- Chạy test MySQL khi `REPORTING_MYSQL_TEST_URL` được cung cấp.

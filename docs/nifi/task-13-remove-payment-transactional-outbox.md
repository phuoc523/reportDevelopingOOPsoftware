# OOP-221 — Remove Payment Transactional Outbox and Clean Up Source Code

## 1. Tổng quan task

- Mã task: OOP-221.
- Tên task: Remove Payment Transactional Outbox and Clean Up Source Code.
- Mục tiêu: loại bỏ hoàn toàn Payment Transactional Outbox không còn được sử dụng sau khi chuyển đồng bộ Payment sang Apache NiFi.
- Lý do: luồng chính hiện tại là `Order Database → Apache NiFi → Reporting Database`; Kafka/Outbox Payment sang Reporting không còn cần thiết.

## 2. Kiến trúc trước và sau

### Trước khi chuyển

```mermaid
flowchart LR
    OrderDB[(order_db)] -->|payments| PaymentOutbox[Payment Transactional Outbox]
    PaymentOutbox -->|Kafka payment-events.v1| Reporting[Reporting Payment Consumer]
    Reporting --> Transactions[(transactions)]
```

### Sau khi chuyển

```mermaid
flowchart LR
    OrderDB[(order_db.payments)] -->|updated_at| NiFi[Apache NiFi]
    NiFi -->|UPSERT theo reference| ReportingDB[(scentstation_reporting.transactions)]
    Dispense[Dispense Outbox] --> Kafka[Kafka]
    Kafka --> Operation[Operation Service]
```

Payment Reporting không còn dùng Payment Outbox hay Kafka. Các Outbox khác như Dispense và Alert Handoff tiếp tục được giữ.

## 3. Các file đã chỉnh sửa

| File | Vai trò trước | Thay đổi |
|---|---|---|
| `services/order-service/database/schema.sql` | Khởi tạo và migration idempotent của schema Order | Thêm `DROP TABLE IF EXISTS payment_event_outbox` trong cơ chế khởi tạo hiện có |

Không có file source hoặc file ngoài phạm vi được chỉnh sửa trong OOP-221.

## 4. Các file đã xóa

Các class Payment Outbox đã được xóa trong thay đổi OOP-219 trước OOP-221:

- `services/order-service/src/main/java/com/scentstation/order/entity/PaymentEventOutbox.java`
- `services/order-service/src/main/java/com/scentstation/order/repository/jpa/PaymentEventOutboxRepository.java`
- `services/order-service/src/main/java/com/scentstation/order/event/PaymentEventOutboxPublisher.java`
- `services/order-service/src/main/java/com/scentstation/order/event/PaymentChangedEvent.java`

Trong phiên OOP-221 hiện tại không phát hiện file Payment Outbox thực thi còn tồn tại để xóa thêm.

## 5. Thay đổi PaymentJpaAdapter

Tình trạng hiện tại của `PaymentJpaAdapter` đã không còn dependency hoặc logic Payment Outbox:

- Constructor không nhận `PaymentEventOutboxRepository`.
- `saveIfAbsent()` chỉ lưu `Payment` khi chưa tồn tại.
- `save()` chỉ lưu Payment.
- `deleteAll()` không xóa bảng/record Payment Outbox.
- Không còn `enqueue()` hoặc tạo `PaymentEventOutbox`.

Các nghiệp vụ được giữ nguyên:

- Tạo Payment.
- Cập nhật trạng thái PENDING/PAID/FAILED/EXPIRED.
- Callback và xác minh payment.
- Truy vấn Payment theo reference hoặc order.
- Callback event/replay.

## 6. Database Migration

Repository không sử dụng Flyway/Liquibase. Order Service sử dụng Spring SQL initialization
với `schema-locations: classpath:database/schema.sql` và `ddl-auto: validate`.

Lệnh migration thực tế được thêm vào `services/order-service/database/schema.sql`:

```sql
DROP TABLE IF EXISTS payment_event_outbox;
```

Lệnh này:

- Chỉ tác động đến `payment_event_outbox`.
- Không sửa hoặc DROP bảng khác.
- Không xóa dữ liệu trong `orders`, `payments`, `order_items`, `payment_callback_events` hoặc `dispense_event_outbox`.
- Có thể chạy lại an toàn nhờ `IF EXISTS`.

Migration được áp dụng bằng cách khởi động lại Order Service với file schema mới
built vào image/container. Không cần SQL thủ công vì Spring SQL initialization chạy
`schema.sql` khi service khởi động.

### Kiểm tra source schema

```sql
SELECT table_name
FROM information_schema.tables
WHERE table_schema = DATABASE()
  AND table_name IN (
    'payment_event_outbox',
    'payment_callback_events',
    'dispense_event_outbox',
    'orders',
    'payments',
    'order_items'
  );
```

Kết quả live mong muốn:

- `payment_event_outbox`: không tồn tại.
- `payment_callback_events`: tồn tại.
- `dispense_event_outbox`: tồn tại.
- `orders`: tồn tại.
- `payments`: tồn tại.
- `order_items`: tồn tại.

### Kiểm tra live database

Kết quả đã kiểm tra trên container `scentstation-local-order-db-1`:

```text
dispense_event_outbox
order_items
orders
payment_callback_events
payments
```

`payment_event_outbox` không còn trong kết quả.

## 7. Các thành phần được giữ nguyên

| Thành phần | Lý do giữ |
|---|---|
| `DispenseEventOutbox.java` | Vẫn phục vụ Dispense Event → Operation |
| `DispenseEventOutboxRepository.java` | Vẫn truy vấn Dispense outbox |
| `DispenseEventOutboxPublisher.java` | Vẫn publish Dispense Event qua Kafka |
| `dispense_event_outbox` | Còn được Dispense Kafka flow sử dụng |
| `AlertHandoffOutbox` | Còn thuộc luồng Machine Alert/Notification |
| `alert_handoff_outbox` | Đã xác nhận còn tồn tại trong Machine database |
| `payment_callback_events` | Phục vụ callback idempotency và Payment verification |
| `spring-kafka` trong Order | Cần thiết cho Dispense Publisher |

Không sửa Notification Service, Operation Service, Machine Service hoặc Reporting Service.

## 8. Kiểm thử

### Compile

Docker build Order Service đã thực hiện:

```powershell
docker compose up -d --build order-service
```

Kết quả Docker Maven build:

- `BUILD SUCCESS`.
- Java source compile thành công.

### Unit/Integration test

Lệnh:

```powershell
Set-Location services/order-service
mvn test
```

Kết quả thực tế:

- 70 test.
- 0 failure.
- 0 error.
- 2 skipped.
- `BUILD SUCCESS`.

### Service health

Container:

```text
scentstation-local-order-service-1: Up (healthy)
```

Actuator kiểm tra trong container:

```json
{"status":"UP","groups":["liveness","readiness"]}
```

### Kết quả tìm kiếm tham chiếu

Đã tìm trong source, SQL, YAML và XML của Order Service. Không còn:

- `PaymentEventOutbox`
- `PaymentEventOutboxRepository`
- `PaymentEventOutboxPublisher`
- `payment_event_outbox`
- `Payment Outbox`
- `Payment Event Kafka`

`DROP TABLE IF EXISTS payment_event_outbox` trong `schema.sql` là migration hợp lệ,
không phải code thực thi hoặc tham chiếu còn dùng.

## 9. Hướng dẫn kiểm tra sau triển khai

1. Kiểm tra Order Service container đã rebuild và trạng thái `healthy`.
2. Kiểm tra endpoint payment có thể tạo Payment.
3. Kiểm tra callback có thể chuyển Payment sang PAID/FAILED/EXPIRED.
4. Kiểm tra NiFi tiếp tục đọc `payments.updated_at`.
5. Kiểm tra NiFi UPSERT Payment vào Reporting theo `reference`.
6. Kiểm tra `dispense_event_outbox` vẫn tồn tại.
7. Kiểm tra `payment_callback_events` vẫn tồn tại.
8. Kiểm tra `alert_handoff_outbox` vẫn tồn tại trong Machine database.
9. Kiểm tra Payment Kafka topic không xuất hiện trong luồng Payment mới.

## 10. Kết luận

OOP-221 đã hoàn thành các thay đổi source/schema có thể thực hiện an toàn:

- Không còn code thực thi Payment Outbox trong Order Service.
- `PaymentJpaAdapter` không còn dependency hoặc enqueue Payment Outbox.
- Kafka dependency được giữ vì Dispense Event vẫn sử dụng.
- `payment_event_outbox` đã được DROP từ live Order Database.
- `payment_callback_events`, `dispense_event_outbox`, `orders`, `payments`,
  `order_items` vẫn tồn tại.
- `alert_handoff_outbox` vẫn tồn tại trong Machine database.

Công việc còn lại là xác nhận NiFi incremental trong chu kỳ runtime sau restart,
vì đây thuộc kiểm thử vận hành NiFi và không thay đổi flow/config.

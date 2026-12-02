# OOP-220 — Migrate Reporting Synchronization from Kafka to NiFi

## 1. Tổng quan

OOP-220 kiểm tra và hoàn thiện việc chuyển cơ chế đồng bộ Payment sang Reporting
từ Kafka/Transactional Outbox sang Apache NiFi. OOP-218 và OOP-219 đã xử lý phần
NiFi Incremental và source schema; repository hiện được rà soát để loại bỏ cấu hình,
outbox hoặc tài liệu còn sót.

## 2. Mục tiêu chuyển đổi

- Apache NiFi là cơ chế đồng bộ Payment → Reporting chính thức.
- Reporting không còn Payment Kafka Consumer.
- Không còn Scheduled Task/polling tự động ghi dữ liệu Reporting trùng với NiFi.
- Kafka tiếp tục phục vụ Notification và Operation.
- Reporting APIs truy vấn và báo cáo tiếp tục hoạt động.
- API replay thủ công chỉ phục vụ quản trị/recovery/backfill.

## 3. Phạm vi thực hiện

Thay đổi được giới hạn trong cấu hình Docker Compose liên quan Payment Reporting,
manual replay client của Reporting, tài liệu Reporting/Kafka và tài liệu OOP-220.

Không sửa NiFi flow runtime, Notification Service, Operation Service, API Gateway,
Frontend, Kiosk, logic Payment hay các service ngoài phạm vi.

## 4. Kiến trúc trước khi chuyển đổi

```mermaid
flowchart LR
    OrderDB[(Order Database)] -->|Payment save| Outbox[Payment Outbox]
    Outbox -->|Kafka payment-events.v1| Consumer[Reporting Payment Consumer]
    Consumer --> ReportingDB[(Reporting Database)]
    Reporting[Reporting APIs] --> ReportingDB
```

Repository historical vẫn có tài liệu và cấu hình mô tả luồng này, nhưng source
code hiện tại không còn Producer/Consumer Payment.

## 5. Kiến trúc sau khi chuyển đổi

```mermaid
flowchart LR
    OrderDB[(order_db.payments)] -->|NiFi JDBC + updated_at| NiFi[Apache NiFi]
    NiFi -->|UPSERT reference| ReportingDB[(scentstation_reporting.transactions)]
    ReportingDB --> Reporting[Reporting APIs & Reports]
    Admin[Admin/Recovery] -->|Manual internal replay| Reporting
    Machine[Machine Service] -->|machine-alert.v1| Notification[Notification Service]
    Dispense[Dispense Outbox] -->|dispense-events.v1| Operation[Operation Service]
```

## 6. Vai trò Apache NiFi

NiFi Process Group `ScentStation-ETL-Sync` giữ các Processor:

- `Extract-Payment-Data`
- `Extract-Incremental-Payment-Data`
- `Transform-Payment-Data`
- `Load-Transaction-Data`
- `Save-ETL-Errors`

Luồng incremental dùng `QueryDatabaseTableRecord`, Maximum-value Column
`updated_at`, lịch 5 phút và UPSERT Update Key `reference`. Không tạo lại hoặc
chỉnh sửa flow runtime trong OOP-220.

## 7. Vai trò Kafka trong Notification và Operation

Kafka vẫn được giữ cho:

- `machine-alert.v1`: Machine → Notification Service.
- `dispense-events.v1`: Order → Operation Service.
- Các topic `.DLT` tương ứng.

Không sửa hoặc xóa Notification Service, Operation Service, Firebase integration,
Kafka broker/topic Notification/Operation hoặc dependency Kafka dùng chung.

## 8. Vấn đề phát hiện trong source code

- Phần source Payment Kafka đã không còn trong Reporting.
- Không còn `@KafkaListener`, `KafkaTemplate`, `spring-kafka` hay Kafka
  payment configuration trong Reporting.
- Không còn `@Scheduled` trong Reporting.
- Không còn Payment outbox, repository, producer hoặc Payment Event trong
  Order source sau OOP-219.
- Docker Compose và tài liệu kiến trúc vẫn chứa các cấu hình/topic Payment cũ.
- Manual replay API vẫn tồn tại và không được gọi tự động.
- Manual replay client có lỗi xử lý JDK read timeout:
  timeout có thể trả `CancellationException`, không được ánh xạ thành 502.

## 9. Các thành phần Kafka Payment Reporting đã loại bỏ

Trong source hiện tại không còn:

- `PaymentEventKafkaConsumer`
- `PaymentChangedEvent` của Reporting
- `PaymentEventPayloadException`
- `PaymentEventKafkaConfig`
- `PaymentEventKafkaConsumerTest`

OOP-220 xác nhận không còn class tương tự trong Reporting; không tạo lại class.

## 10. Transactional Outbox đã loại bỏ

Sau rà soát, source Order không còn:

- `PaymentEventOutbox`
- `PaymentEventOutboxRepository`
- `PaymentEventOutboxPublisher`
- `PaymentChangedEvent` producer

Các thành phần chỉ thuộc Payment → Reporting đã không còn. Dispense Outbox và
các outbox/producer khác không liên quan được giữ lại.

## 11. Những thành phần Kafka được giữ lại

- Kafka Broker và Infrastructure trong Docker Compose.
- Machine Alert Kafka Producer/Consumer.
- Dispense Outbox và Kafka Producer.
- Dispense Kafka Consumer trong Operation.
- Kafka dependency của Notification, Operation và Order Dispense.
- Topic `machine-alert.v1`, `dispense-events.v1` và DLT tương ứng.

## 12. Các API đồng bộ được kiểm tra

Reporting có hai internal endpoint:

| Endpoint | Vai trò |
|---|---|
| `POST /api/reporting/internal/transactions/sync` | Nhận dữ liệu sync thủ công/quản trị và gọi UPSERT idempotent |
| `POST /api/reporting/internal/transactions/sync-from-order/{reference}` | Replay thủ công một Payment từ Order |

Hai endpoint không được `@Scheduled`, không có poller gọi tự động và không chạy
song song trong payment hot path. Chúng được giữ cho Recovery/Backfill.

## 13. API đồng bộ thủ công được giữ lại

`OrderPaymentClient` gọi API Order theo reference, sau đó
`OrderPaymentSyncService` chuyển dữ liệu sang `TransactionService.syncTransaction`.
`TransactionService` kiểm tra reference, scope, timestamp và trạng thái, rồi tạo hoặc
cập nhật bằng pessimistic locking.

API này cần API key qua `X-Internal-Api-Key` và không thay đổi API contract.

## 14. Cơ chế đồng bộ tự động trùng lặp

- Không có Payment Kafka Listener trong Reporting.
- Không có Payment Kafka Producer trong source Order.
- Không có `@Scheduled` trong Reporting.
- Không có poller Reporting gọi Order theo chu kỳ.
- NiFi được xem là cơ chế đồng bộ tự động Payment duy nhất.

## 15. Các file đã tạo

| File | Mục đích |
|---|---|
| `docs/nifi/task-12-migrate-reporting-synchronization-from-kafka-to-nifi.md` | Tài liệu chuyển đổi OOP-220 |

## 16. Các file đã chỉnh sửa

| File | Thay đổi |
|---|---|
| `docker-compose.yml` | Xóa env/topic Payment Reporting cũ; giữ Kafka Notification/Operation/Dispense |
| `services/reporting-service/src/main/java/com/scentstation/reporting/client/OrderPaymentClient.java` | Bắt `CancellationException` và trả HTTP 502 cho read timeout |
| `docs/reporting-integration.md` | Cập nhật kiến trúc Payment từ NiFi thay Kafka |
| `docs/kafka-integration.md` | Loại Payment Reporting khỏi bảng flow Kafka; giữ Dispense/Notification |
| `services/reporting-service/README.md` | Cập nhật mô tả đồng bộ và replay thủ công |

## 17. Các file đã xóa

Không xóa file source mới trong OOP-220 vì các class Payment Kafka/Outbox đã
được loại bỏ ở thay đổi trước. OOP-220 không drop code hay topic Notification/
Operation.

## 18. Cấu hình Kafka trong Reporting

Reporting Service hiện không có `spring-kafka`, Kafka config hoặc Payment Kafka
environment trong source. Docker Compose không còn các biến:

- `REPORTING_KAFKA_ENABLED`
- `REPORTING_KAFKA_PAYMENT_TOPIC`
- `REPORTING_KAFKA_GROUP_ID`
- `REPORTING_KAFKA_RETRY_ATTEMPTS`
- `REPORTING_KAFKA_RETRY_BACKOFF_MS`
- `REPORTING_KAFKA_DEAD_LETTER_TOPIC`

## 19. Cấu hình và vai trò NiFi

Không thay đổi persisted flow/export hoặc Controller Services. Lệnh/kiểm tra code
chỉ xác nhận repository đã không còn cơ chế đồng bộ Payment song song. Trạng thái
Running, queue, State và Recovery cần xác nhận trực tiếp trên NiFi UI/API.

## 20. Cách kiểm tra dữ liệu

### Source Payment

```sql
SELECT reference, order_id, amount, currency, status, created_at, paid_at,
       updated_at
FROM payments
WHERE reference = 'OOP220-TEST';
```

### Target Transaction

```sql
SELECT reference, order_id, tenant_id, machine_id, slot_id, product_id,
       amount, currency, status, created_at, paid_at
FROM transactions
WHERE reference = 'OOP220-TEST';
```

### Kiểm tra trùng

```sql
SELECT reference, COUNT(*) AS row_count
FROM transactions
WHERE reference = 'OOP220-TEST'
GROUP BY reference;
```

Kết quả mong muốn là một dòng và các giá trị nghiệp vụ khớp nguồn trong giới hạn
precision của bảng đích.

## 21. Cách xác nhận không có hai cơ chế đồng bộ

```powershell
rg -n "PaymentEventKafka|@KafkaListener|KafkaTemplate|payment-events\.v1|@Scheduled" services/reporting-service
rg -n "PaymentEventOutbox|PaymentChangedEvent|PaymentEventOutboxPublisher" services/order-service
```

Không có kết quả mong muốn trong Reporting cho Payment listener/topic/scheduled
task, và không có kết quả trong source Order cho Payment outbox.

## 22. Kiểm thử đã thực hiện

### Order Service

```powershell
cd services/order-service
mvn test
```

Kết quả:

- 70 test.
- 0 failure.
- 0 error.
- 2 skipped.
- BUILD SUCCESS.

### Reporting Service

```powershell
cd services/reporting-service
mvn "-DargLine=-Dnet.bytebuddy.experimental=true" test
```

Lần chạy đầu phát hiện timeout test trả `CancellationException` thay vì
`ResponseStatusException`; code đã được sửa để bắt timeout cancellation.
Sau sửa, kết quả:

- 200 test.
- 0 failure.
- 0 error.
- 9 skipped.
- BUILD SUCCESS.

Các MySQL opt-in test được skip khi không có env integration.

## 23. Kiểm thử thủ công còn lại

### NiFi

- Process Group và Processor đang Running.
- Controller Services Enabled.
- Incremental Processor lấy Payment sau khoảng chu kỳ 5 phút.
- Restart NiFi không mất State hoặc bỏ sót Payment.
- Queue và failure relationship hoạt động.

### Kafka

- Notification topic/consumer vẫn nhận được Machine Alert.
- Operation Consumer vẫn nhận Dispense event.
- Kafka broker/topic không bị ảnh hưởng bởi việc bỏ topic Payment.

### Docker/MySQL

- `docker compose up` tạo đủ topic Notification/Operation.
- So sánh data source và target.
- Xác nhận không tạo dòng trùng theo `reference`.

## 24. Bảng đối chiếu yêu cầu

| Yêu cầu | Trạng thái | Kết quả |
|---|---|---|
| NiFi là cơ chế Payment Reporting chính | COMPLETED trong source | Không còn Producer/Consumer Payment/Poller trong source |
| Reporting không còn Payment Kafka Consumer | COMPLETED | Không còn listener/config/class |
| Không còn đồng bộ tự động trùng lặp | COMPLETED trong source | Không có Scheduled/Poller Payment |
| Payment Outbox chỉ dành Reporting đã loại bỏ | COMPLETED | Không còn source/entity/repository/publisher Payment |
| Kafka Notification/Operation được giữ | COMPLETED | Không sửa Notification/Operation; topic/code vẫn tồn tại |
| Reporting API query/report vẫn hoạt động | COMPLETED qua test | 200 test BUILD SUCCESS |
| Manual sync/recovery vẫn tồn tại | COMPLETED | Hai internal endpoint được giữ |
| Cấu hình Docker dư thừa được dọn | COMPLETED | Bỏ env/topic Payment khỏi Compose |
| Tài liệu kiến trúc được cập nhật | COMPLETED | Các tài liệu hiện tại đã cập nhật |
| NiFi runtime đã được xác nhận live | PARTIALLY COMPLETED | Cần UI/API và docker/runtime |
| Kafka runtime đã được xác nhận live | NOT COMPLETED | Cần kiểm tra trên Docker/Kafka |

## 25. Hướng dẫn vận hành

1. Chạy `docker compose up -d --build`.
2. Start NiFi Process Group `ScentStation-ETL-Sync`.
3. Tạo hoặc cập nhật Payment trong Order.
4. Chờ chu kỳ incremental.
5. Đối chiếu bảng `payments` và `transactions`.
6. Dùng internal sync chỉ khi cần replay/backfill.
7. Kiểm tra không có payment topic Kafka trong luồng runtime mới.
8. Kiểm tra Notification và Operation topic/consumer vẫn hoạt động.

## 26. Hạn chế còn lại

- Không xác nhận được NiFi Processor Running và State restart qua UI/API trong
  environment hiện tại.
- Không chạy MySQL integration vì env opt-in không được cung cấp.
- Không kiểm chứng Kafka Notification/Operation trên broker runtime trong phiên
  này; source và cấu hình được giữ nguyên nhưng cần test Docker thủ công.

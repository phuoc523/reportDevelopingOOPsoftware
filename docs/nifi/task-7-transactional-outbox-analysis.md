# Task 7: Phân tích Transactional Outbox và chuẩn bị chuyển Payment Reporting sang Apache NiFi

## 1. Thông tin Task

- **Tên Task:** Analyze Existing Kafka and Transactional Outbox Mechanisms.
- **Mục tiêu Task:** Xác minh cơ chế Transactional Outbox hiện hữu và phân tích Payment, Dispense Event, Machine Alert trước khi đề xuất chuyển riêng luồng Payment Reporting sang Apache NiFi.
- **Phạm vi phân tích:** Source code, cấu hình, schema, test và tài liệu hiện tại của Order, Reporting, Operation, Machine và Notification Service; Kafka; Apache NiFi; các luồng dữ liệu liên quan.
- **Kết quả mong đợi:** Báo cáo evidence-based, danh sách thành phần Payment Kafka có thể loại bỏ hoặc điều chỉnh, danh sách thành phần bắt buộc giữ lại, phạm vi refactor và checklist điều kiện trước migration.
- **Trạng thái:** **Analysis / Documentation only — chưa thay đổi source code.**

Tài liệu này không khẳng định migration đã hoàn tất. Theo source code hiện tại, Apache NiFi vẫn là luồng đồng bộ Payment qua dữ liệu, trong khi Kafka là cơ chế event của các luồng hiện hữu; đề xuất chuyển luồng cần được triển khai ở giai đoạn sau.

## 2. Tổng quan kiến trúc hiện tại

### 2.1. Vai trò của các service

| Service | Vai trò liên quan đến Task 7 |
|---|---|
| Order Service | Quản lý payment và dispense; ghi Payment/Dispense Outbox cùng transaction nghiệp vụ; publisher đọc outbox và gửi Kafka. |
| Reporting Service | Nhận Payment Event qua Kafka, xác thực payload và đồng bộ thành transaction trong Reporting DB. |
| Operation Service | Nhận Dispense Event qua Kafka và ghi nhận tiêu thụ tồn kho theo `commandId`. |
| Machine Service | Tạo và cập nhật cảnh báo máy; hỗ trợ handoff HTTP hoặc Kafka; duy trì `AlertHandoffOutbox` để retry. |
| Notification Service | Nhận machine alert qua Kafka hoặc HTTP và xử lý thông báo, trong đó có cơ chế Firebase delivery queue. |
| Apache Kafka | Truyền các event bất đồng bộ: Payment, Dispense và Machine Alert. |
| Apache NiFi | Đã có luồng ETL đọc `order_db.payments`, transform và ghi `scentstation_reporting.transactions` theo tài liệu Task 5. |

### 2.2. Ba luồng giao tiếp

| Luồng | Kiến trúc hiện trạng đã xác minh |
|---|---|
| Payment Reporting | Order Service → Outbox → Kafka `payment-events.v1` → Reporting Service → Reporting DB. Tài liệu NiFi Task 5 cũng ghi nhận một luồng ETL thử nghiệm trực tiếp: Order DB `payments` → NiFi → Reporting DB `transactions`. |
| Dispense Event | Order Service → Dispense Outbox → Kafka `dispense-events.v1` → Operation Service → Operation DB. |
| Machine Alert | Machine Service tạo Machine Alert và handoff record. Nếu Kafka được bật, gửi Kafka `machine-alert.v1` đến Notification Service; còn có đường HTTP đến notification/maintenance service. |

Mục tiêu kiến trúc sau migration phải được hiểu là:

```mermaid
flowchart LR
    A["Order DB"] -->|"Payment Reporting"| B["Apache NiFi"]
    B --> C["Reporting DB"]
    D["Order Service"] -->|"dispense-events.v1"| E["Kafka"]
    E --> F["Operation Service"]
    G["Machine Service"] -->|"machine-alert.v1"| H["Kafka"]
    H --> I["Notification Service"]
```

## 3. Tài liệu phân tích Transactional Outbox

### 3.1. Transactional Outbox là gì?

Transactional Outbox là mẫu kiến trúc lưu thay đổi nghiệp vụ và một bản ghi event trong cùng một database transaction. Khi transaction commit thành công, Publisher có thể đọc outbox và phát event ra message broker.

Mục đích:

- Tránh mất event khi giao tiếp Kafka thất bại hoặc service đích tạm thời không khả dụng.
- Tránh inconsistency giữa trạng thái transaction đã commit và việc event chưa được gửi.
- Cho phép retry mà không rollback dữ liệu nghiệp vụ đã được xác nhận.

### 3.2. Nguyên lý hoạt động

1. Ghi dữ liệu nghiệp vụ và dòng outbox trong cùng transaction.
2. Commit transaction.
3. Publisher định kỳ lấy các dòng đến lượt retry.
4. Publisher gửi Event lên Kafka và chờ acknowledgement trong một khoảng timeout.
5. Khi gửi thành công, xóa dòng outbox.
6. Khi gửi thất bại, tăng `attemptCount`, tính lại `nextAttemptAt` bằng backoff và lưu lại dòng outbox.
7. Event tồn đọng tiếp tục được lấy lại ở lần chạy scheduled.
8. Consumer có thể dùng DLT khi payload không hợp lệ hoặc khi retry của broker-side consumer thất bại.

ScentStation có hai kiểu triển khai Outbox trong phạm vi code:

- **Order Outbox Publisher:** đọc repository theo `nextAttemptAt`, gửi Kafka, xóa dòng sau khi acknowledgement thành công.
- **Machine Alert Handoff Outbox:** lưu event theo từng target; Kafka hoặc HTTP có thể là cơ chế giao hàng; retry job đọc cùng repository và xóa khi target đã nhận.

### 3.3. Các đặc điểm quan trọng

- **At-least-once delivery:** crash sau khi Kafka nhận Event nhưng trước khi xóa outbox có thể gửi lại Event.
- **Duplicate message:** consumer phải xử lý replay theo business key.
- **Idempotency:** Payment Consumer dựa trên `reference`; Dispense Consumer dựa trên `commandId`; Machine Notification cần event validation và xử lý notification hiện có.
- **Retry:** Publisher và consumer đều có cơ chế retry, nhưng phạm vi và cấu hình khác nhau.
- **Event consistency:** event mô tả trạng thái đã được ghi trong database ở thời điểm tương ứng.
- **Transaction consistency:** dữ liệu nghiệp vụ và outbox được ghi cùng transaction tại Order/Machine Service khi source code xác nhận.

### 3.4. Transactional Outbox trong ScentStation

#### Payment Outbox

| Thành phần | File | Service | Vai trò |
|---|---|---|---|
| Outbox Entity | `services/order-service/src/main/java/com/scentstation/order/entity/PaymentEventOutbox.java` | Order | Lưu event theo `eventId = reference:status` và dữ liệu tenant/machine/slot/product/payment. |
| Repository | `services/order-service/src/main/java/com/scentstation/order/repository/jpa/PaymentEventOutboxRepository.java` | Order | Lấy tối đa 100 dòng đến hạn retry. |
| Publisher | `services/order-service/src/main/java/com/scentstation/order/event/PaymentEventOutboxPublisher.java` | Order | Gửi `PaymentChangedEvent` đến payment topic; retry exponential đến tối đa 3600 giây. |
| Event DTO — producer | `services/order-service/src/main/java/com/scentstation/order/event/PaymentChangedEvent.java` | Order | Payload producer. |
| Kafka Consumer | `services/reporting-service/src/main/java/com/scentstation/reporting/event/PaymentEventKafkaConsumer.java` | Reporting | Validate và đồng bộ payment thành transaction. |
| Event DTO — consumer | `services/reporting-service/src/main/java/com/scentstation/reporting/event/PaymentChangedEvent.java` | Reporting | Payload consumer. |
| Kafka configuration | `services/reporting-service/src/main/java/com/scentstation/reporting/config/PaymentEventKafkaConfig.java` | Reporting | Retry 5 lần theo cấu hình mặc định và publish DLT. |
| Metrics | `services/order-service/src/main/java/com/scentstation/order/event/OrderOutboxMetrics.java` | Order | Export gauge chung cho cả Payment và Dispense. |

Việc ghi payment và outbox cùng transaction được thực hiện trong `PaymentJpaAdapter`:

- `services/order-service/src/main/java/com/scentstation/order/repository/jpa/PaymentJpaAdapter.java`
- `save()` và `saveIfAbsent()` có `@Transactional`.
- `enqueue()` tạo `PaymentEventOutbox` và chỉ lưu nếu `eventId` chưa tồn tại.

#### Dispense Outbox

| Thành phần | File | Service | Vai trò |
|---|---|---|---|
| Outbox Entity | `services/order-service/src/main/java/com/scentstation/order/entity/DispenseEventOutbox.java` | Order | Lưu dispense theo `commandId`. |
| Repository | `services/order-service/src/main/java/com/scentstation/order/repository/jpa/DispenseEventOutboxRepository.java` | Order | Lấy dòng đến hạn retry, tối đa 100 dòng/lần. |
| Publisher | `services/order-service/src/main/java/com/scentstation/order/event/DispenseEventOutboxPublisher.java` | Order | Gửi `dispense-events.v1`, backoff giống Payment. |
| Event DTO — producer | `services/order-service/src/main/java/com/scentstation/order/event/DispenseCompletedEvent.java` | Order | Payload producer. |
| Kafka Consumer | `services/operation-service/src/main/java/com/scentstation/operation/event/DispenseEventKafkaConsumer.java` | Operation | Validate và ghi nhận dispense/inventory. |
| Kafka configuration | `services/operation-service/src/main/java/com/scentstation/operation/config/DispenseEventKafkaConfig.java` | Operation | Retry và DLT `dispense-events.v1.DLT`. |
| Idempotency | `services/operation-service/src/main/java/com/scentstation/operation/inventory/consumption/service/DispenseConsumptionService.java` | Operation | Nếu đã tồn tại `tenantId + commandId`, trả lại consumption hiện có thay vì trừ tồn kho lại. |

#### Machine Alert Handoff

| Thành phần | File | Service | Vai trò |
|---|---|---|---|
| Outbox Entity | `services/machine-service/src/main/java/com/scentstation/entity/AlertHandoffOutbox.java` | Machine | Lưu từng target handoff cho notification/maintenance. |
| Repository | `services/machine-service/src/main/java/com/scentstation/repository/AlertHandoffOutboxRepository.java` | Machine | Lấy dòng đến hạn retry và xóa theo event/target. |
| Handoff service | `services/machine-service/src/main/java/com/scentstation/service/AlertHandoffOutboxService.java` | Machine | Ghi outbox trong transaction. |
| After-commit HTTP/Kafka client | `services/machine-service/src/main/java/com/scentstation/service/AlertHandoffClient.java` | Machine | Sau commit: Kafka nếu bật, ngược lại HTTP; maintenance có thể dùng HTTP. |
| Retry Job | `services/machine-service/src/main/java/com/scentstation/service/AlertHandoffOutboxRetryJob.java` | Machine | Gửi lại Kafka/HTTP với backoff tối đa 3600 giây. |
| Cleanup | `services/machine-service/src/main/java/com/scentstation/service/AlertHandoffOutboxCleanupService.java` | Machine | Xóa dòng đã giao cho đúng target. |
| Kafka Publisher | `services/machine-service/src/main/java/com/scentstation/service/MachineAlertKafkaPublisher.java` | Machine | Gửi `MachineAlertChangedEvent` đến Kafka. |
| Kafka Consumer | `services/notification-service/src/main/java/com/scentstation/notification/event/MachineAlertKafkaConsumer.java` | Notification | Validate và xử lý alert. |
| Kafka configuration | `services/notification-service/src/main/java/com/scentstation/notification/config/MachineAlertKafkaConfig.java` | Notification | Retry và DLT cho alert. |

## 4. Phân tích chi tiết các luồng Kafka hiện tại

### 4.1. Payment Event — Order Service → Kafka → Reporting Service

Trình tự đã xác minh:

1. `PaymentJpaAdapter.save()` hoặc `saveIfAbsent()` lưu trạng thái payment trong transaction.
2. `enqueue()` tạo `PaymentEventOutbox` trong cùng transaction.
3. `PaymentEventOutboxPublisher` định kỳ chọn tối đa 100 dòng đến hạn và gửi đến topic payment.
4. Topic mặc định là `payment-events.v1`.
5. Publisher dùng key `reference`, chờ Kafka acknowledgement tối đa 10 giây, sau đó xóa outbox.
6. Khi lỗi, `attemptCount` tăng và `nextAttemptAt` được đặt theo backoff exponential.
7. Reporting Consumer validate `eventVersion`, event ID, reference, order ID, amount, currency, status, timestamps.
8. `TransactionService.syncTransaction()` upsert/đồng bộ theo payment reference.

Các event và cấu hình chính:

- Producer: `PaymentChangedEvent`.
- Consumer: `PaymentChangedEvent`.
- Producer Topic: `order.events.kafka.payment-topic`, env `ORDER_KAFKA_PAYMENT_TOPIC`, mặc định `payment-events.v1`.
- Consumer Topic: `reporting.events.kafka.payment-topic`, env `REPORTING_KAFKA_PAYMENT_TOPIC`, mặc định `payment-events.v1`.
- Consumer Group: `reporting.events.kafka.group-id`, env `REPORTING_KAFKA_GROUP_ID`, mặc định `reporting-payment-v1`.
- DLT: `payment-events.v1.DLT`.

Error handling có hai tầng:

- Outbox Publisher retry dòng chưa gửi.
- Reporting Kafka `DefaultErrorHandler` retry theo cấu hình và gửi payload không retryable sang DLT.

Idempotency đã được kiểm tra trong code: bảng transaction có unique reference và `TransactionService` xử lý replay; consumer test xác nhận event hợp lệ được chuyển sang `syncTransaction()`. Chi tiết cập nhật trạng thái cần xem `TransactionService`.

### 4.2. Dispense Event — Order Service → Kafka → Operation Service

Trình tự đã xác minh:

1. Khi dispense command thành trạng thái `DISPENSED`, `DispensingJpaAdapter` tạo `DispenseEventOutbox`.
2. Outbox có `eventId = dispense:<commandId>` để tránh tạo trùng.
3. `DispenseEventOutboxPublisher` gửi `DispenseCompletedEvent` đến `dispense-events.v1`, key là `commandId`.
4. Gửi thành công: xóa outbox; thất bại: retry schedule với backoff.
5. Operation Consumer validate `eventVersion`, `eventId`, `commandId`, tenant/machine/slot, `dispenseType` và `result`.
6. `DispenseConsumptionService` tìm consumption theo `tenantId + commandId`; nếu đã tồn tại, không trừ inventory lần hai.

Thông tin chính:

- Event DTO: `DispenseCompletedEvent`.
- Topic: `dispense-events.v1`.
- DLT: `dispense-events.v1.DLT`.
- Idempotency key: `tenantId + commandId`.
- Unit/integration test liên quan:
  - `services/operation-service/src/test/java/com/scentstation/operation/event/DispenseEventKafkaConsumerTest.java`
  - `services/operation-service/src/test/java/com/scentstation/operation/inventory/integration/DispenseIdempotencyIntegrationTest.java`

Luồng này không thuộc phạm vi thay thế bằng NiFi.

### 4.3. Machine Alert — Machine Service → Kafka → Notification Service

Luồng thực tế phức tạp hơn một luồng Kafka đơn thuần:

1. `MachineAlertService` lưu alert và tạo `MachineAlertChangedEvent`.
2. Với notification, hoặc Kafka hoặc HTTP được cấu hình, service tạo dòng `AlertHandoffOutbox` cho target `notification`.
3. Với alert `CRITICAL` hoặc `ESCALATED`, nếu maintenance URL được cấu hình, tạo dòng cho target `maintenance`.
4. Sau transaction commit, `AlertHandoffClient`:
   - ưu tiên Kafka khi `machine.notification.kafka.enabled=true`;
   - nếu Kafka tắt thì gọi notification HTTP nếu URL tồn tại;
   - gọi maintenance HTTP cho điều kiện tương ứng.
5. Khi Kafka đã acknowledge, outbox notification được xóa.
6. Khi Kafka/HTTP thất bại, `AlertHandoffOutboxRetryJob` định kỳ retry tối đa 100 dòng đến hạn.
7. Notification Consumer nhận event và validate bằng Bean Validation.
8. Notification service xử lý alert và có thể tạo Firebase delivery jobs; delivery Firebase có retry riêng.

Event và cấu hình chính:

- Event: `MachineAlertChangedEvent`.
- Topic producer/consumer: `machine-alert.v1`.
- DLT: `machine-alert.v1.DLT`.
- Group: `notification-service-v1`.
- Kafka enable: `machine.notification.kafka.enabled` và `notification.kafka.enabled`.
- HTTP fallback: `MACHINE_NOTIFICATION_SERVICE_URL`, `MACHINE_MAINTENANCE_SERVICE_URL`.

Cơ chế này cần được giữ nguyên trong migration Payment. Không được giả định Machine Alert chỉ là Kafka: source code hỗ trợ đồng thời outbox, Kafka và HTTP fallback.

## 5. Kiến trúc mục tiêu sau khi chuyển Payment Reporting sang NiFi

### 5.1. Payment Reporting

Target Architecture đề xuất:

```mermaid
flowchart LR
    A["Order DB\npayments"] -->|"Extract"| B["Apache NiFi\nExtract"]
    B -->|"Transform"| C["Apache NiFi\nTransform"]
    C -->|"UPSERT / Load"| D["Reporting DB\ntransactions"]
```

Theo tài liệu Task 5:

- Extract: `QueryDatabaseTableRecord` đọc `order_db.payments`.
- Transform: `UpdateRecord` chuẩn hóa `status` thành chữ in hoa.
- Load: `PutDatabaseRecord` ghi `scentstation_reporting.transactions`.
- Load sử dụng `UPSERT`, Update Key `reference`.

Vai trò NiFi thay thế:

- **Extract:** đọc dữ liệu payment từ Order DB thay vì chờ payment event từ Kafka.
- **Transform:** chuẩn hóa dữ liệu và mapping các trường phù hợp với Reporting schema.
- **Load:** ghi đích bằng UPSERT để replay không tạo trùng trong phạm vi key `reference`.
- **Error handling:** cần bổ sung cơ chế phát hiện và chạy lại failure, theo dõi backlog và cảnh báo; tài liệu Task 5 xác nhận chưa có nhánh `failure` riêng.

Các trường đã ghi nhận ở luồng Task 5 gồm `reference`, `order_id`, `amount`, `currency`, `status`, `created_at`, `paid_at`; scope fields `tenantId`, `machineId`, `slotId`, `productId` đã tồn tại trong Kafka payload nhưng chưa được xác minh có mapping đầy đủ trong tài liệu NiFi hiện tại. Trước migration cần xác minh schema và mapping thực tế.

### 5.2. Dispense Event

Giữ nguyên:

```text
Order Service -> dispense-events.v1 -> Operation Service
```

Không chuyển sang NiFi vì:

- Đây là event điều khiển nghiệp vụ inventory thực tế.
- Có outbox riêng, publisher riêng và idempotency theo `commandId`.
- Operation Service trừ tồn kho theo rule domain.
- Kafka Topic và DLT riêng tránh xung đột với payment.

### 5.3. Machine Alert

Giữ nguyên Kafka và cơ chế handoff/hybrid:

```text
Machine Service -> machine-alert.v1 -> Notification Service
```

Có cơ chế HTTP fallback và maintenance handoff nên không thể đơn giản loại bỏ Kafka mà không tái xác nhận yêu cầu vận hành.

### 5.4. So sánh trước và sau

| Luồng | Trạng thái hiện tại | Target Architecture | Thành phần gửi | Thành phần nhận | Thay đổi |
|---|---|---|---|---|---|
| Payment Reporting | Kafka event + Outbox; NiFi ETL đã được thử nghiệm theo Task 5 | Order DB → NiFi → Reporting DB | NiFi Extract đọc `payments` | NiFi Load ghi `transactions` | Dự kiến loại Payment Kafka sau kiểm chứng; không xác nhận migration đã thành công |
| Dispense Event | Outbox → `dispense-events.v1` → Operation | Giữ nguyên | Dispense Outbox Publisher | Operation Kafka Consumer | Không thay đổi |
| Machine Alert | HTTP/Kafka hybrid + Alert Handoff Outbox | Giữ nguyên Kafka và HTTP fallback nếu cần | MachineAlertKafkaPublisher hoặc HTTP client | Notification/Maintenance | Không thay đổi |

## 6. Danh sách file có thể xem xét loại bỏ

Chỉ liệt kê các thành phần đã xác minh và không tìm thấy dependency ngoài luồng Payment, hoặc đã xác minh là một phần riêng của luồng này. Việc loại bỏ là đề xuất, không được thực hiện trong Task 7.

| STT | Tên file | Đường dẫn | Service | Vai trò hiện tại | Có thể loại bỏ khi nào | Điều kiện trước khi loại bỏ |
|---:|---|---|---|---|---|---|
| 1 | `PaymentEventOutbox` | `services/order-service/src/main/java/com/scentstation/order/entity/PaymentEventOutbox.java` | Order | Entity Payment Outbox | Có thể loại bỏ sau khi migration NiFi được chạy song song và Kafka Payment không còn dependency | Xác nhận không còn writer/metric/test/config tạo hoặc đọc payment outbox |
| 2 | `PaymentEventOutboxRepository` | `services/order-service/src/main/java/com/scentstation/order/repository/jpa/PaymentEventOutboxRepository.java` | Order | Repository truy vấn Payment Outbox | Có thể loại bỏ sau migration hoàn tất | Kiểm tra Publisher, metrics và test không còn dependency |
| 3 | `PaymentEventOutboxPublisher` | `services/order-service/src/main/java/com/scentstation/order/event/PaymentEventOutboxPublisher.java` | Order | Gửi payment event | Có thể loại bỏ sau song song/soát dữ liệu | Tắt hoặc tách feature flag Payment riêng, không ảnh hưởng Dispense |
| 4 | `PaymentChangedEvent` (producer) | `services/order-service/src/main/java/com/scentstation/order/event/PaymentChangedEvent.java` | Order | DTO Producer | Chỉ điều chỉnh hoặc loại bỏ khi payment event không còn sử dụng | Tìm mọi import/constructor và quyết định xem DTO còn dùng API/test khác |
| 5 | `PaymentChangedEvent` (consumer) | `services/reporting-service/src/main/java/com/scentstation/reporting/event/PaymentChangedEvent.java` | Reporting | DTO Consumer | Có thể loại bỏ sau khi Payment Consumer tắt và không còn test/config sử dụng | Xác nhận không còn Kafka listener hoặc integration test phụ thuộc |
| 6 | `PaymentEventKafkaConsumer` | `services/reporting-service/src/main/java/com/scentstation/reporting/event/PaymentEventKafkaConsumer.java` | Reporting | Nhận payment event | Có thể loại bỏ sau NiFi ổn định | Reporting API vẫn hoạt động và không còn luồng Kafka cần consumer |
| 7 | `PaymentEventKafkaConfig` | `services/reporting-service/src/main/java/com/scentstation/reporting/config/PaymentEventKafkaConfig.java` | Reporting | Retry/DLT của Payment Consumer | Có thể loại bỏ sau Payment Kafka tắt | Xác nhận không còn consumer hoặc topic khác dùng bean DLT này |
| 8 | `PaymentJpaAdapter` — phần `enqueue/paymentOutbox` | `services/order-service/src/main/java/com/scentstation/order/repository/jpa/PaymentJpaAdapter.java` | Order | Ghi payment và tạo Payment Outbox | Chỉ điều chỉnh phần outbox, không xóa toàn bộ adapter | Payment business logic phải được bảo toàn; không xóa payment repository hoặc callback |
| 9 | `payment_event_outbox` — schema | `services/order-service/database/schema.sql` | Order | Bảng Payment Outbox | Chỉ loại bỏ sau migration và purge/rollback window | Backup, xác nhận không còn publisher đọc, migration schema được thiết kế cẩn trọng |

Các cấu hình Payment Kafka phải được xem là candidates điều chỉnh/xóa cục bộ, không xóa Kafka dùng chung:

- `order.events.kafka.payment-topic` và `ORDER_KAFKA_PAYMENT_TOPIC`.
- `reporting.events.kafka.enabled`, `reporting.events.kafka.payment-topic`, `REPORTING_KAFKA_PAYMENT_TOPIC`, `REPORTING_KAFKA_GROUP_ID`, `REPORTING_KAFKA_DEAD_LETTER_TOPIC`.

**Cảnh báo:** `order.events.kafka.enabled` là feature flag dùng chung cho cả Payment và Dispense Publishers. Không được tắt flag này chỉ để loại bỏ Payment Publisher vì hành động đó cũng tắt Dispense Publisher.

## 7. Danh sách file bắt buộc giữ lại

### 7.1. Dispense Event Kafka

| STT | Tên file | Đường dẫn | Service | Vai trò | Lý do giữ |
|---:|---|---|---|---|---|
| 1 | `DispenseEventOutbox` | `services/order-service/src/main/java/com/scentstation/order/entity/DispenseEventOutbox.java` | Order | Outbox dispense | Có khóa `commandId`; giữ cho cross-service inventory consistency |
| 2 | `DispenseEventOutboxRepository` | `services/order-service/src/main/java/com/scentstation/order/repository/jpa/DispenseEventOutboxRepository.java` | Order | Repository và retry query | Publisher đọc theo next attempt |
| 3 | `DispenseEventOutboxPublisher` | `services/order-service/src/main/java/com/scentstation/order/event/DispenseEventOutboxPublisher.java` | Order | Gửi dispense event | Luồng không chuyển sang NiFi |
| 4 | `DispenseCompletedEvent` — producer | `services/order-service/src/main/java/com/scentstation/order/event/DispenseCompletedEvent.java` | Order | DTO | Phục vụ topic `dispense-events.v1` |
| 5 | `DispenseEventKafkaConsumer` | `services/operation-service/src/main/java/com/scentstation/operation/event/DispenseEventKafkaConsumer.java` | Operation | Consumer inventory | Tiếp tục được dùng bởi Operation |
| 6 | `DispenseConsumptionService` | `services/operation-service/src/main/java/com/scentstation/operation/inventory/consumption/service/DispenseConsumptionService.java` | Operation | Idempotency và trừ inventory | Phải giữ để replay không trừ tồn kho hai lần |
| 7 | `DispenseEventKafkaConfig` | `services/operation-service/src/main/java/com/scentstation/operation/config/DispenseEventKafkaConfig.java` | Operation | Retry và DLT | Cơ chế lỗi riêng của Dispense |

### 7.2. Machine Alert Kafka

| STT | Tên file | Đường dẫn | Service | Vai trò | Lý do giữ |
|---:|---|---|---|---|---|
| 1 | `AlertHandoffOutbox` | `services/machine-service/src/main/java/com/scentstation/entity/AlertHandoffOutbox.java` | Machine | Handoff outbox theo target | Hỗ trợ Kafka/HTTP và retry |
| 2 | `AlertHandoffOutboxRepository` | `services/machine-service/src/main/java/com/scentstation/repository/AlertHandoffOutboxRepository.java` | Machine | Retry/cleanup query | Dùng cho notification và maintenance |
| 3 | `AlertHandoffClient` | `services/machine-service/src/main/java/com/scentstation/service/AlertHandoffClient.java` | Machine | After-commit handoff | Giữ cả Kafka và HTTP fallback |
| 4 | `AlertHandoffOutboxRetryJob` | `services/machine-service/src/main/java/com/scentstation/service/AlertHandoffOutboxRetryJob.java` | Machine | Scheduled retry | Không thuộc Payment migration |
| 5 | `MachineAlertKafkaPublisher` | `services/machine-service/src/main/java/com/scentstation/service/MachineAlertKafkaPublisher.java` | Machine | Gửi alert | Topic `machine-alert.v1` |
| 6 | `MachineAlertKafkaConsumer` | `services/notification-service/src/main/java/com/scentstation/notification/event/MachineAlertKafkaConsumer.java` | Notification | Nhận và validate alert | Luồng cảnh báo không chuyển |
| 7 | `MachineAlertKafkaConfig` | `services/notification-service/src/main/java/com/scentstation/notification/config/MachineAlertKafkaConfig.java` | Notification | Retry và DLT | Giữ cơ chế lỗi riêng |

### 7.3. Thành phần dùng chung

| STT | Tên file | Đường dẫn | Vai trò | Lý do giữ |
|---:|---|---|---|---|
| 1 | `OrderOutboxMetrics` | `services/order-service/src/main/java/com/scentstation/order/event/OrderOutboxMetrics.java` | Gauge Payment và Dispense | Nếu Payment bị loại bỏ, điều chỉnh gauge Payment riêng thay vì xóa class chung |
| 2 | `application.yml` của Order | `services/order-service/src/main/resources/application.yml` | Kafka bootstrap, shared enabled flag, outbox polling | Vẫn cần cho Dispense |
| 3 | `application.yml`/properties của các service | Các file cấu hình tương ứng | Kafka dùng chung trong service | Phải tách cấu hình payment trước khi tắt riêng payment |
| 4 | `docker-compose.yml` | `docker-compose.yml` | Kafka broker/topic provisioning | Vẫn phải giữ topic Dispense/Machine và broker |

## 8. Phạm vi Refactor và thành phần không bị ảnh hưởng

### 8.1. Proposed Refactor

Giai đoạn triển khai sau này chỉ nên thực hiện:

- Chuẩn bị NiFi đọc Payment data theo khóa incremental và mapping schema đã xác minh.
- Cài đặt và kiểm chứng Transform/UPSERT.
- Kiểm thử so sánh song song Kafka và NiFi trong window chuyển đổi.
- Tách cấu hình/payment publisher khỏi `order.events.kafka.enabled` nếu cần.
- Loại Payment Kafka integration sau khi dữ liệu NiFi được xác nhận ổn định.
- Giữ nguyên Kafka cho Dispense và Machine Alert.

### 8.2. Thành phần không bị ảnh hưởng

- Payment business logic, Order creation, Order management và Payment storage.
- `PaymentJpaAdapter` ở phần lưu payment/callback; chỉ phần tạo Payment Outbox mới được xem xét điều chỉnh.
- Dispense Outbox, Publisher, Consumer, Inventory Consumption và Idempotency.
- Machine alert handoff, AlertHandoffOutbox, retry/cleanup và HTTP fallback.
- Notification Kafka Consumer và Firebase delivery.
- Reporting API và Dashboard: schema/API cần được bảo toàn hoặc kiểm chứng sau migration.

### 8.3. File/cấu hình cần đặc biệt cẩn trọng

- `OrderOutboxMetrics.java`: chứa cả gauge Payment và Dispense.
- `PaymentJpaAdapter.java`: không chỉ Payment Outbox mà còn lưu payment/callback.
- `application.yml` của Order: `order.events.kafka.enabled=false` sẽ tắt cả Payment và Dispense Publishers.
- Topic Kafka dùng chung/riêng:
  - `payment-events.v1`
  - `dispense-events.v1`
  - `machine-alert.v1`
- Schema table `payment_event_outbox`, `dispense_event_outbox`, `alert_handoff_outbox`.
- Feature flags Kafka từng service:
  - Order `ORDER_KAFKA_ENABLED`
  - Reporting `REPORTING_KAFKA_ENABLED`
  - Operation `OPERATION_KAFKA_ENABLED`
  - Machine `MACHINE_NOTIFICATION_KAFKA_ENABLED`
  - Notification `NOTIFICATION_KAFKA_ENABLED`

Không được tắt `ORDER_KAFKA_ENABLED` chỉ để loại Payment nếu chưa đảm bảo rằng Dispense được tách cấu hình hoặc không bị ảnh hưởng trong giai đoạn tương ứng.

### 8.4. Rủi ro cần kiểm soát

- Xóa nhầm Payment class đang được metric hoặc test dùng chung.
- Tắt nhầm shared Kafka flag làm gián đoạn Dispense.
- Tắt nhầm Machine Kafka hoặc HTTP fallback.
- Thiếu bản ghi Reporting trong window cutover.
- Tạo bản ghi trùng do incremental key hoặc UPSERT không hợp lệ.
- Thiếu scope `tenantId`, `machineId`, `slotId`, `productId` ở target mapping.
- NiFi chạy thất bại hoặc queue backlog nhưng không có monitoring.
- Reporting API/Dashboard cache giữ dữ liệu cũ.
- Kafka có event Payment replay trong khi NiFi cũng đang đồng bộ, gây duplicate hoặc conflict.

## 9. Điều kiện trước khi loại bỏ Payment Kafka

- [ ] NiFi đọc đúng dữ liệu từ Order DB.
- [ ] NiFi Transform dữ liệu chính xác.
- [ ] NiFi ghi đúng vào Reporting DB.
- [ ] Không thiếu hoặc trùng bản ghi.
- [ ] `tenantId`, `machineId`, `slotId`, `productId` và thông tin giao dịch được đồng bộ đúng theo schema thực tế.
- [ ] NiFi có cơ chế xử lý lỗi, retry, replay và monitoring.
- [ ] Incremental extraction hoặc soát toàn bộ nguồn được xác định rõ.
- [ ] Reporting API vẫn hoạt động sau cutover.
- [ ] Reporting Dashboard vẫn hiển thị dữ liệu đúng.
- [ ] Dispense Event Kafka vẫn hoạt động.
- [ ] Machine Alert Kafka vẫn hoạt động.
- [ ] Notification Service vẫn nhận được cảnh báo.
- [ ] Không còn consumer, publisher, DTO, test hoặc cấu hình bắt buộc payment listener chạy.
- [ ] Có rollback plan về Payment Kafka trong window cutover.
- [ ] Có xác nhận backup/schema migration trước khi xóa bảng `payment_event_outbox`.

## 10. Kế hoạch triển khai đề xuất

### Giai đoạn 1: Phân tích và xác minh hiện trạng

- **Mục tiêu:** Chốt source-of-truth, topic, event và outbox của ba luồng.
- **Kết quả mong đợi:** Kết luận migration chỉ áp dụng Payment; Inventory và Machine Alert không thay đổi.

### Giai đoạn 2: Chuẩn bị và kiểm chứng NiFi

- **Mục tiêu:** Xác minh schema `payments`, target `transactions`, incremental key và controller services.
- **Kết quả mong đợi:** Data mapping có thể xác minh tenant/scope, lỗi và retry được theo dõi.

### Giai đoạn 3: Kiểm thử đồng bộ dữ liệu Payment

- **Mục tiêu:** Chạy NiFi trong môi trường kiểm thử hoặc song song.
- **Kết quả mong đợi:** Không thiếu, không trùng; cập nhật trạng thái cũ được ghi đúng.

### Giai đoạn 4: Tách cấu hình Payment Kafka

- **Mục tiêu:** Không tắt Kafka chung làm gián đoạn Dispense.
- **Kết quả mong đợi:** Payment có feature/config tách riêng, Dispense vẫn giữ `order.events.kafka.enabled`.

### Giai đoạn 5: Loại bỏ Payment Kafka integration

- **Mục tiêu:** Xóa hoặc điều chỉnh payment outbox/publisher/consumer/DLT khi NiFi đã ổn định.
- **Kết quả mong đợi:** Chỉ Payment Kafka bị loại; `PaymentJpaAdapter` vẫn giữ payment business logic.

### Giai đoạn 6: Regression Test hai luồng Kafka còn lại

- **Mục tiêu:** Kiểm thử Dispense và Machine Alert end-to-end.
- **Kết quả mong đợi:** Inventory không trừ trùng; Notification nhận và xử lý alert.

### Giai đoạn 7: Kiểm tra Reporting API và Dashboard

- **Mục tiêu:** Xác nhận target data được API/cache/dashboard đọc đúng.
- **Kết quả mong đợi:** Reporting hoạt động sau cutover, không thiếu hoặc sai số liệu.

## 11. Kết quả thực hiện Task 7

- Đã phân tích Payment Reporting qua `payment-events.v1`, Dispense qua `dispense-events.v1`, và Machine Alert qua `machine-alert.v1`.
- Đã xác minh Payment và Dispense Outbox trong Order Service; đã xác minh `AlertHandoffOutbox` và retry/hybrid handoff trong Machine Service.
- Đã xác minh NiFi Payment ETL từ tài liệu Task 5: đọc `order_db.payments`, transform `status`, ghi `scentstation_reporting.transactions` bằng UPSERT.
- Proposed migration chỉ chuyển Payment Reporting sang NiFi.
- Dispense và Machine Alert được giữ trên Kafka/handoff hiện tại.
- Đã liệt kê Payment Kafka candidates có thể loại bỏ hoặc điều chỉnh sau migration.
- Đã liệt kê các thành phần bắt buộc giữ để bảo toàn hai luồng còn lại.
- Đã nêu rủi ro, scope refactor và checklist cutover.

Kết quả này là **phân tích và lập tài liệu**, không phải triển khai refactor, không phải migration thành công và không xác nhận mọi luồng NiFi/Kafka hoạt động ngoài bằng chứng đã ghi trong repository.

## 12. Evidence — Hình ảnh minh chứng

Khu vực dưới đây dành cho người dùng bổ sung ba Sequence Diagram đã vẽ. Các đường dẫn là placeholder; thư mục `images` chưa được tạo và Task 7 không giả định tệp ảnh đã tồn tại.

### 12.1. Payment Event — Order → Kafka → Reporting

Luồng Payment Reporting hiện tại trước khi chuyển sang NiFi.

![Payment Event Sequence Diagram](./images/payment-event-sequence.png)

### 12.2. Dispense Event — Order → Kafka → Operation

Luồng xử lý Dispense Event tiếp tục sử dụng Kafka.

![Dispense Event Sequence Diagram](./images/dispense-event-sequence.png)

### 12.3. Machine Alert — Machine → Kafka → Notification

Luồng cảnh báo tiếp tục sử dụng Kafka hoặc HTTP fallback theo cấu hình.

![Machine Alert Sequence Diagram](./images/machine-alert-sequence.png)

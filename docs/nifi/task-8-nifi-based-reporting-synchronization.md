# Task OOP-216: Design NiFi-Based Reporting Synchronization

## 1. Task Information

- **Task ID:** OOP-216
- **Task Name:** Design NiFi-Based Reporting Synchronization
- **Objective:** Thiết kế kiến trúc đồng bộ dữ liệu Reporting mới bằng Apache NiFi, thay thế theo hướng dự kiến luồng Payment Kafka Consumer và Payment Outbox đang hiện hữu.
- **Scope:** Thiết kế luồng dữ liệu từ `order_db` sang `scentstation_reporting`, mapping ba bảng nguồn `payments`, `orders`, `order_items` sang bảng đích `transactions`, nạp ban đầu, đồng bộ tăng dần, xử lý lỗi và quyền truy cập Database.
- **Expected Deliverables:**
  1. Kiến trúc NiFi-Based Reporting mới.
  2. Thiết kế quy trình ETL bằng Apache NiFi.
  3. Bản mapping dữ liệu có bằng chứng từ Schema.
  4. Thiết kế Initial Load và Incremental Synchronization.
  5. Thiết kế retry, error và recovery.
  6. Thiết kế least-privilege Database access.
  7. Internal Data Access Agreement.
  8. Trạng thái thiết kế và danh sách điểm cần xác nhận.

Tài liệu này là tài liệu thiết kế. Nó không khẳng định Payment Kafka đã được thay thế, cũng không xác nhận luồng NiFi đã được triển khai hoặc phê duyệt thay thế luồng hiện hữu.

## 2. Current Architecture Analysis

### 2.1. Payment Outbox

Order Service lưu payment cùng với dòng `PaymentEventOutbox` trong cùng Database transaction thông qua `PaymentJpaAdapter`. Bảng `payment_event_outbox` được định nghĩa trong `services/order-service/database/schema.sql`.

Outbox lưu thông tin event như `eventId`, `paymentReference`, `orderId`, `tenantId`, `machineId`, `slotId`, `productId`, `amount`, `currency`, `paymentStatus`, `paymentCreatedAt`, `paidAt`, `occurredAt`, `attemptCount`, `nextAttemptAt` và `createdAt`.

Cơ chế này theo mẫu Transactional Outbox: dữ liệu nghiệp vụ và event được commit cùng transaction; Publisher sau đó đọc các dòng đến hạn và gửi Kafka.

### 2.2. Payment Kafka Publisher

`PaymentEventOutboxPublisher` trong Order Service định kỳ lấy tối đa 100 dòng đến hạn retry, gửi `PaymentChangedEvent` tới topic mặc định `payment-events.v1`, dùng `reference` làm key và chờ acknowledgement tối đa 10 giây.

Khi Kafka acknowledge thành công, Publisher xóa dòng Outbox. Khi lỗi, nó tăng `attemptCount` và tính lại `nextAttemptAt` bằng exponential backoff, tối đa 3600 giây.

`order.events.kafka.enabled` là feature dùng chung cho Publisher. Không được tắt feature này chỉ để loại Payment Publisher, vì việc đó có thể làm gián đoạn Dispense Publisher.

### 2.3. Payment Kafka Consumer

`PaymentEventKafkaConsumer` trong Reporting Service nhận topic `payment-events.v1` mặc định, nhóm mặc định `reporting-payment-v1`, validate payload rồi gọi `TransactionService.syncTransaction()`.

Reporting Transaction Service xử lý dữ liệu theo `reference` và hỗ trợ replay theo cơ chế:

- tìm transaction theo `reference`;
- tạo transaction mới nếu chưa tồn tại;
- từ chối xung đột dữ liệu không đổi được;
- cập nhật trạng thái khi transaction đang `PENDING`;
- bảo vệ trạng thái terminal.

### 2.4. Cách Reporting nhận Payment Event hiện tại

Luồng hiện tại đã xác minh là:

```text
Order Service
  -> ghi payment và payment_event_outbox cùng transaction
  -> PaymentEventOutboxPublisher
  -> Kafka topic payment-events.v1
  -> PaymentEventKafkaConsumer
  -> TransactionService.syncTransaction()
  -> scentstation_reporting.transactions
```

Reporting còn có cơ chế đọc lại payment từ Order Service qua HTTP theo `reference`, nhưng cơ chế này là đồng bộ/reconciliation API hiện hữu, không phải luồng NiFi.

### 2.5. Các thành phần liên quan đến đồng bộ Payment

- `PaymentEventOutbox` và `PaymentEventOutboxRepository`.
- `PaymentEventOutboxPublisher`.
- `PaymentChangedEvent` ở producer và consumer.
- `PaymentEventKafkaConsumer`.
- `PaymentEventKafkaConfig`.
- `TransactionService` và `TransactionRepository`.
- Bảng `transactions` trong Reporting Database.

### 2.6. Phân biệt phạm vi thay thế

- **Payment Kafka Synchronization:** là phần dự kiến thay thế bằng NiFi Database-to-Database synchronization.
- **Dispense Event Kafka:** luồng `dispense-events.v1` phục vụ Operation/Inventory, idempotency theo `commandId`, không thuộc phạm vi thay thế.
- **Machine Alert Kafka:** luồng `machine-alert.v1` phục vụ Notification, đồng thời có HTTP fallback và `AlertHandoffOutbox`, không thuộc phạm vi thay thế.

Không đề xuất xóa toàn bộ Apache Kafka khỏi ScentStation.

## 3. Proposed NiFi-Based Reporting Architecture

Kiến trúc mục tiêu đề xuất cho Payment Reporting:

```text
Order Service
  -> quản lý payment trong order_db
  -> Apache NiFi
  -> scentstation_reporting.transactions
  -> Reporting Service
```

### Vai trò từng thành phần

- **Order Service:** tiếp tục sở hữu dữ liệu payment và transaction nghiệp vụ. NiFi chỉ đọc dữ liệu được cấp quyền; không thay đổi database nghiệp vụ.
- **Order Database (`order_db`):** là nguồn dữ liệu. NiFi sử dụng bảng `payments` làm source chính, kết hợp `orders` và `order_items` để lấy scope data.
- **Apache NiFi:** thực hiện Extract, Transform và Load; theo dõi batch, Failure FlowFile, retry và provenance.
- **Reporting Database (`scentstation_reporting`):** là nơi lưu bản sao giao dịch phục vụ Reporting.
- **Reporting Service:** tiếp tục đọc và tổng hợp dữ liệu từ bảng `transactions`; không phụ thuộc vào source table của Order Service.

### Thành phần Payment Kafka cũ dự kiến thay thế

Sau khi NiFi đạt tiêu chí cutover, Payment Outbox Publisher và Reporting Payment Kafka Consumer có thể được loại bỏ riêng cho luồng Payment. Việc này cần chạy song song, đối chiếu và rollback plan trước. Không được loại bỏ:

- Dispense Outbox và Dispense Kafka;
- Machine Alert Handoff, Kafka hoặc HTTP fallback;
- Kafka broker và cấu hình dùng chung trừ khi từng luồng được tách riêng rõ ràng.

### Sơ đồ 1 – NiFi-Based Reporting Architecture

**Mục đích:** Minh họa kiến trúc đồng bộ dữ liệu Reporting mới bằng Apache NiFi.

**Thành phần cần xuất hiện:**

- Order Service.
- Order Database (`order_db`) với `payments`, `orders`, `order_items`.
- Apache NiFi Process Group `ScentStation-ETL-Sync`.
- Reporting Database (`scentstation_reporting`) với `transactions`.
- Reporting Service.
- Hai luồng Kafka còn lại: Dispense và Machine Alert.

**Luồng xử lý cần thể hiện:**

1. Order Service ghi và duy trì payment trong `order_db`.
2. NiFi đọc các bảng nguồn bằng JDBC Controller Services.
3. NiFi JOIN, transform và UPSERT dữ liệu sang `transactions`.
4. Reporting Service truy vấn dữ liệu trong Reporting Database.
5. Payment Kafka là luồng cần thay thế sau cutover; nó không còn là đường đồng bộ chính.
6. Dispense Kafka và Machine Alert không đi qua NiFi này.

## 4. Apache NiFi ETL Design

### 4.1. Extract

Tài liệu Task 5 đã ghi nhận một triển khai thực tế:

- Processor: `QueryDatabaseTableRecord`.
- Tên: `Extract-Payment-Data`.
- Nguồn: `order_db.payments`.
- Controller Service: `OrderDB-Connection-Pool`.
- Record Writer: `Order-JSON-Writer`.
- Maximum-value Columns: để trống trong triển khai thử nghiệm, nên luồng đọc lại toàn bộ bảng.

Thiết kế đề xuất cần:

- đọc `payments` làm source chính;
- JOIN theo `payments.order_id = orders.id`;
- lấy scope `tenant_id`, `machine_id`, `slot_id` từ `orders`;
- JOIN `order_items` theo `order_items.order_id = orders.id` nếu có quy tắc chọn `product_id` đã được chấp thuận;
- giới hạn batch và sử dụng incremental strategy thay toàn bộ full scan sau khi marker được xác minh.

### 4.2. Transform

`UpdateRecord` có thể chuẩn hóa:

- `status` sang uppercase.
- `order_id` sang string trước khi ghi `transactions.order_id`.
- `currency` sang uppercase.
- trim khoảng trắng trong `reference`.
- chuyển Decimal từ source sang precision phù hợp target.
- xử lý PAID: `paid_at` phải có khi `status = PAID`, theo validation hiện hữu.

Không tự tạo trường mới ngoài Schema đã xác minh. `qr_payload`, `expires_at` không được map vào `transactions` vì không có cột đích tương ứng đã xác minh.

### 4.3. Load

- Processor: `PutDatabaseRecord`.
- Bảng đích: `transactions`.
- Controller Service: `ReportingDB-Connection-Pool`.
- Statement Type: `UPSERT`.
- Update Key: `reference`.
- `id` là identity của bảng đích và không được ghi từ source.
- Unique `reference` được sử dụng để chặn trùng.

Tài liệu Task 5 đã ghi nhận luồng thực tế với ba Processor: `Extract-Payment-Data`, `Transform-Payment-Data`, `Load-Transaction-Data`, các Connection `success`, và `UPSERT` theo `reference`. Đây là bằng chứng implementation/test cơ bản, không bao gồm retry, failure handling hoặc incremental changed-data detection hoàn chỉnh.

### Vai trò các Processor và Controller Services

| Thành phần | Vai trò |
|---|---|
| `QueryDatabaseTableRecord` | Trích xuất Payment và dữ liệu JOIN phục vụ batch. |
| `UpdateRecord` | Chuẩn hóa và mapping record. |
| `PutDatabaseRecord` | Thực hiện UPSERT theo `reference` vào Reporting. |
| `OrderDB-Connection-Pool` | Cung cấp JDBC connection chỉ-đọc tới `order_db`. |
| `ReportingDB-Connection-Pool` | Cung cấp JDBC connection ghi/đọc tới `scentstation_reporting`. |
| `Order-JSON-Reader` | Giải mã record JSON trong transform. |
| `Order-JSON-Writer` | Ghi record JSON giữa các Processor. |
| Failure/Retry relationship | Thiết kế đề xuất, chưa xác nhận triển khai thực tế. |

### Sơ đồ 2 – Apache NiFi ETL Workflow

**Mục đích:** Minh họa Extract–Transform–Load cho payment reporting.

**Processor cần xuất hiện:**

- `Extract-Payment-Data`.
- `Transform-Payment-Data`.
- `Load-Transaction-Data`.
- Processor failure handling/route, retry hoặc quarantine nếu được triển khai.

**Controller Services cần xuất hiện:**

- `OrderDB-Connection-Pool`.
- `ReportingDB-Connection-Pool`.
- `Order-JSON-Reader`.
- `Order-JSON-Writer`.

**Luồng xử lý cần thể hiện:**

1. `Extract-Payment-Data` đọc `payments`, có thể JOIN `orders` và `order_items`.
2. Connection `success` chuyển record sang `Transform-Payment-Data`.
3. Transform chuẩn hóa `status`, `currency`, `order_id` và JOIN fields.
4. Connection `success` chuyển record sang `Load-Transaction-Data`.
5. Load ghi bảng `transactions` bằng UPSERT `reference`.
6. Nhánh `failure`, `retry` và `original` hoặc `quarantine` phải được tách rõ trong thiết kế đề xuất.

## 5. Source-to-Target Data Mapping

Các tên bảng và cột được xác minh từ:

- `services/order-service/database/schema.sql`;
- `services/reporting-service/src/main/resources/schema.sql`;
- `services/order-service/src/main/java/com/scentstation/order/entity/*.java`;
- `services/reporting-service/src/main/java/com/scentstation/reporting/entity/Transaction.java`;
- tài liệu NiFi Task 5.

| Source Table | Source Column | Target Table | Target Column | Transformation / Rule |
|---|---|---|---|---|
| `order_db.payments` | `reference` | `scentstation_reporting.transactions` | `reference` | Trim và giữ nguyên; UNIQUE/UPSERT key. |
| `order_db.payments` | `order_id` | `scentstation_reporting.transactions` | `order_id` | Chuyển BIGINT sang VARCHAR qua biểu diễn chuỗi. |
| `order_db.payments` | `amount` | `scentstation_reporting.transactions` | `amount` | Copy với quy tắc làm tròn/precision do loại đích DECIMAL(15,2) xác định. Quy tắc làm tròn cụ thể cần xác nhận. |
| `order_db.payments` | `currency` | `scentstation_reporting.transactions` | `currency` | Trim và uppercase. |
| `order_db.payments` | `status` | `scentstation_reporting.transactions` | `status` | Trim và uppercase. Giá trị hợp lệ hiện được dùng: `PENDING`, `PAID`, `FAILED`, `EXPIRED`, `REFUNDED`. |
| `order_db.payments` | `created_at` | `scentstation_reporting.transactions` | `created_at` | Copy; chuẩn hóa timezone/theo precision đã thống nhất. |
| `order_db.payments` | `paid_at` | `scentstation_reporting.transactions` | `paid_at` | Copy hoặc `NULL`; nếu `status=PAID` thì paid_at phải có theo validation hiện hữu. |
| `order_db.orders` | `tenant_id` | `scentstation_reporting.transactions` | `tenant_id` | JOIN qua `payments.order_id = orders.id`; copy nếu không rỗng. |
| `order_db.orders` | `machine_id` | `scentstation_reporting.transactions` | `machine_id` | JOIN qua `payments.order_id = orders.id`; copy nếu không rỗng. |
| `order_db.orders` | `slot_id` | `scentstation_reporting.transactions` | `slot_id` | JOIN qua `payments.order_id = orders.id`; copy nếu không rỗng. |
| `order_db.order_items` | `product_id` | `scentstation_reporting.transactions` | `product_id` | JOIN qua `order_items.order_id = orders.id`; quy tắc khi một đơn có nhiều dòng và chọn product nào **Not verified – cần xác nhận**. |
| `order_db.payments` | `qr_payload` | `scentstation_reporting.transactions` | Not verified / no target column | Không map; không có cột đích đã xác minh. |
| `order_db.payments` | `expires_at` | `scentstation_reporting.transactions` | Not verified / no target column | Không map; không có cột đích đã xác minh. |
| `order_db.orders` | `id` | `scentstation_reporting.transactions` | `id` | Không lấy source; đích dùng identity. |

### Quy tắc JOIN

- Quan hệ chính: `payments.order_id = orders.id`.
- Quan hệ scope: `orders.id = order_items.order_id`.
- Với đơn chỉ có một `order_items`, `product_id` có thể lấy dòng duy nhất.
- Với đơn nhiều dòng, schema cho phép nhiều `order_items` nhưng không xác minh quy tắc nghiệp vụ để chọn một `product_id` cho transaction duy nhất. Phải chốt quy tắc trước khi production.
- Không suy diễn khóa ngoại từ `order_items.product_id` sang Catalog vì schema không khai báo foreign key.

### Quy tắc reference và chống trùng

- `payments.reference` là PRIMARY KEY và do đó duy nhất trong source.
- `transactions.reference` là UNIQUE.
- Luồng dùng `reference` làm Update Key và UPSERT key.
- Reprocessing cùng một reference phải cập nhật hoặc duy trì cùng bản ghi đích, không tạo bản ghi mới.
- Nếu một reference trong source xung đột với dữ liệu đích hiện hữu, không ghi đè thầm lặng; ghi nhận lỗi/conflict để đối chiếu.

### Sơ đồ 3 – Source-to-Target Database Mapping

**Mục đích:** Minh họa quan hệ từ các bảng nguồn đến bảng đích Reporting.

**Thành phần cần xuất hiện:**

- `order_db.payments`.
- `order_db.orders`.
- `order_db.order_items`.
- Bước JOIN/Transform trong Apache NiFi.
- `scentstation_reporting.transactions`.

**Quan hệ cần thể hiện:**

1. `payments.order_id` nối với `orders.id`.
2. `orders.id` nối với `order_items.order_id`.
3. Từ `payments` lấy reference, order_id, amount, currency, status, created_at, paid_at.
4. Từ `orders` lấy tenant_id, machine_id, slot_id.
5. Từ `order_items` lấy product_id theo quy tắc đã xác nhận.
6. Record sau Transform ghi lên `transactions.reference` bằng UPSERT.
7. `transactions.id` là trường sinh tự động và không map trực tiếp.

## 6. Initial Load Design

### Quy trình

1. Kiểm tra kết nối tới `order_db` và `scentstation_reporting`.
2. Kiểm tra Controller Services `OrderDB-Connection-Pool` và `ReportingDB-Connection-Pool` ở trạng thái Enabled.
3. Đọc snapshot dữ liệu lịch sử từ `payments`.
4. JOIN `payments` với `orders` và, nếu quy tắc đã được xác nhận, JOIN `order_items`.
5. Transform status/currency/order_id/timestamps.
6. Validate trường bắt buộc; loại hoặc quarantine record không hợp lệ.
7. UPSERT từng batch hoặc từng record vào `transactions` theo `reference`.
8. Kiểm tra số lượng source batch, số record thành công, số record lỗi và số transaction đích.
9. Đối chiếu reference và trạng thái tối thiểu giữa nguồn và đích.
10. Xác nhận Initial Load đã thành công sau khi không còn batch/record chưa xử lý.

### Xử lý thất bại và chạy lại

- Persist Provenance, batch ID và retry checkpoint.
- Mọi FlowFile hoặc SQL record write lỗi được giữ lại và không đánh dấu chạy hoàn tất.
- Chạy lại từ đầu hoặc từ checkpoint; không tạo bản ghi trùng vì `reference` là UNIQUE và Load dùng UPSERT.
- Trước khi chạy lại, loại bỏ hoặc xử lý bản ghi đã vào queue thất bại nếu dữ liệu đã được ghi thành công nhưng acknowledgement bị mất.
- Không tiếp tục checkpoint/watermark sang phạm vi record chưa được load thành công.

## 7. Incremental Synchronization Design

### Cách xác định dữ liệu mới hoặc thay đổi

Luồng đề xuất cần một marker được xác minh từ source. Dữ liệu có thể được phát hiện bằng:

- `QueryDatabaseTableRecord` có Maximum-value Column;
- polling snapshot và so sánh khóa/status;
- database-trigger hoặc CDC nếu được bổ sung sau bằng quyết định vận hành.

Không thay đổi Schema trong task thiết kế này.

### Watermark

`order_db.payments` không có cột `updated_at` trong Schema đã xác minh. Vì vậy:

- không mặc định `created_at` là watermark hợp lệ;
- không mặc định `updated_at` của `orders` phản ánh thay đổi payment;
- không mặc định `paid_at` bao quát PENDING → FAILED hoặc PENDING → EXPIRED;
- cơ chế incremental theo một hoặc nhiều timestamp cần được xác nhận trước triển khai.

Lựa chọn đề xuất:

1. Thêm/duy trì marker `updated_at` trong `payments` chỉ khi có quyết định và migration Schema được phê duyệt.
2. Hoặc dùng Database CDC/log-based capture nếu hạ tầng hỗ trợ.
3. Hoặc trong giai đoạn đầu, chạy snapshot/full scan và UPSERT theo `reference` để tránh bỏ sót nhưng biết rằng chi phí có thể tăng.

### Phát hiện thay đổi trạng thái thanh toán

Thay đổi trạng thái có thể xảy ra PENDING → PAID, PENDING → FAILED hoặc PENDING → EXPIRED. Vì không có `updated_at` trong `payments`, chưa xác minh cách NiFi nhận biết chính xác lần thay đổi cuối mà không đọc lại hoặc không có CDC.

Thiết kế cần so sánh trạng thái nguồn và target theo `reference` và đồng bộ lại trạng thái nguồn:

- nếu target `PENDING` và source `PAID`, cập nhật status và paid_at;
- nếu target `PENDING` và source `FAILED` hoặc `EXPIRED`, cập nhật status;
- nếu target terminal và source trùng, giữ idempotent;
- nếu có xung đột terminal được xác nhận, đưa record vào lỗi thay vì ghi đè.

### Cách xử lý record cập nhật nhiều lần

- Luôn dùng `reference` làm identity.
- UPSERT theo batch mới nhất.
- Dữ liệu replay phải kết quả giống nhau.
- Nếu hai record snapshot cùng reference xuất hiện trong batch, xử lý theo thứ tự timestamp/sequence đã xác nhận; không lấy một record bất kỳ.

### Cách tránh bỏ sót dữ liệu

- Initial Load tạo baseline hoàn chỉnh.
- Incremental Load dùng overlap window khi timestamp watermark không đơn điệu tuyệt đối.
- Lưu checkpoint sau batch thành công.
- Đối chiếu count hoặc set/hash theo khoảng có thể kiểm chứng.
- Chạy reconciliation full scan theo lịch để phát hiện lệch.

### Cách cập nhật Watermark an toàn

- Chỉ cập nhật sau khi mọi record trong phạm vi đã ghi thành công hoặc đã chuyển sang quarantine có luồng xử lý riêng.
- Không dùng timestamp cao nhất đọc được trong batch nếu có record phía trên cùng marker đang lỗi.
- Khi overlap window được dùng, checkpoint không vượt quá vị trí thấp nhất an toàn đã xác nhận.
- Restart lấy lại checkpoint đã commit; chưa commit thì chạy lại phạm vi overlap.

## 8. Error Handling, Retry and Recovery

| Loại lỗi | Thiết kế xử lý |
|---|---|
| Database connection failure | Mark FlowFile failure, retry theo backoff, không cập nhật checkpoint; gửi cảnh báo sau retry limit. |
| SQL query failure | Dừng hoặc retry Extract với giới hạn; lưu provenance/query context không chứa mật khẩu. |
| Data transformation failure | Chuyển record sang quarantine/error queue, không ghi target; sửa mapping và reprocess sau khi validated. |
| Target Database write failure | UPSERT batch/record thất bại vào retry queue; replay theo `reference`; không update watermark. |
| Duplicate reference | Không tạo bản ghi thứ hai; UPSERT hoặc bỏ duplicate hợp lệ; xung đột dữ liệu khác nhau chuyển sang conflict queue. |
| Invalid/incomplete data | Kiểm tra null, format, status, reference, order_id, amount, currency, created_at; quarantine record. |

### Retry Strategy

- Retry exponential backoff cho lỗi kết nối hoặc lỗi Database tạm thời.
- Tách retry limit cho NiFi Processor và database operation.
- Cấu hình ban đầu đề xuất cần xác nhận; ví dụ 5 retries, backoff tăng dần, sau đó đưa sang queue xử lý lỗi.
- Không retry vô hạn payload không hợp lệ hoặc xung đột dữ liệu; chỉ retry loại lỗi có thể phục hồi.

### Failed FlowFile

- Tách Relationship `failure` trong Processor.
- Route lỗi transform sang quarantine.
- Lưu nguyên record, error reason, timestamp, batch ID và provenance.
- Cung cấp cơ chế reprocess FlowFile sau sửa/cấu hình.

### Recovery after NiFi restart

- NiFi repository/kết nối phải persist Process Group, state và FlowFile repository theo deployment hiện hữu.
- Batch chưa commit được reprocess.
- Transactional load có thể replay vì target identity là `reference`.
- Watermark state chỉ tiếp tục sau successful commit hoặc recovery reconciliation.

### Reprocessing failed records

- Reprocess theo reference, không xử lý lại cục bộ bằng cách insert duplicate.
- Khi record đã tồn tại, UPSERT cập nhật trường theo snapshot hợp lệ.
- Nếu xung đột terminal hoặc dữ liệu cơ sở khác nhau, giữ record trong conflict queue và yêu cầu đối chiếu.

## 9. Database Access Control

### 9.1. Purpose

Mục tiêu là giới hạn Apache NiFi chỉ truy cập dữ liệu nguồn và đích đã thống nhất, tránh quyền ghi nghiệp vụ trong Order Database và tránh quyền quản trị MySQL.

### 9.2. Database Scope

- Source: `order_db`.
- Target: `scentstation_reporting`.

### 9.3. Permission Matrix

| Database / Table | SELECT | INSERT | UPDATE | DELETE | CREATE / DROP / ALTER |
|---|---|---|---|---|---|
| `order_db.payments` | Yes | No | No | No | No |
| `order_db.orders` | Yes | No | No | No | No |
| `order_db.order_items` | Yes | No | No | No | No |
| `scentstation_reporting.transactions` | Yes | Yes | Yes | No | No |

### 9.4. Dedicated NiFi Database Account

- Tài khoản Database đề xuất: `nifi`.
- Tài khoản này chỉ được dùng cho các JDBC connection của NiFi.
- Trong `order_db`, `nifi` chỉ có `SELECT` trên `payments`, `orders`, `order_items`.
- Trong `scentstation_reporting`, `nifi` có `SELECT`, `INSERT`, `UPDATE` trên `transactions`.
- Không cấp quyền `DELETE`, quản trị, CREATE/DROP/ALTER hoặc truy cập bảng ngoài phạm vi.
- Không ghi mật khẩu thật vào tài liệu hoặc repository.
- Tài khoản MySQL `nifi` khác hoàn toàn tài khoản đăng nhập NiFi UI.
- NiFi credentials được quản lý thông qua DBCP Controller Services.

Controller Services đề xuất:

- `OrderDBCPConnectionPool` hoặc tên tương ứng đã triển khai `OrderDB-Connection-Pool`.
- `ReportingDBCPConnectionPool` hoặc tên tương ứng đã triển khai `ReportingDB-Connection-Pool`.

### 9.5. SQL Permission Example

Ví dụ minh họa, không thực thi:

```sql
CREATE USER 'nifi'@'%' IDENTIFIED BY '<PLACEHOLDER_PASSWORD>';

GRANT SELECT ON order_db.payments TO 'nifi'@'%';
GRANT SELECT ON order_db.orders TO 'nifi'@'%';
GRANT SELECT ON order_db.order_items TO 'nifi'@'%';

GRANT SELECT, INSERT, UPDATE
ON scentstation_reporting.transactions
TO 'nifi'@'%';

FLUSH PRIVILEGES;
```

Scope host `'%` là ví dụ, cần thay bằng network/host cụ thể theo môi trường triển khai. Password không được đặt trong tài liệu.

### Sơ đồ 4 – Database Access Control

**Mục đích:** Minh họa quyền truy cập Least Privilege của Apache NiFi.

**Thành phần cần xuất hiện:**

- Tài khoản Database MySQL `nifi`.
- `OrderDBCPConnectionPool` kết nối tới `order_db`.
- `ReportingDBCPConnectionPool` kết nối tới `scentstation_reporting`.
- Bảng nguồn `payments`, `orders`, `order_items`.
- Bảng đích `transactions`.

**Quyền cần thể hiện:**

- `nifi` → source: `SELECT` only.
- `nifi` → target: `SELECT`, `INSERT`, `UPDATE`.
- Không có `DELETE`, `CREATE`, `DROP`, `ALTER`.
- NiFi UI account là một identity khác và không thay thế Database account.

## 10. Internal Data Access Agreement

Thỏa thuận truy cập dữ liệu đề xuất giữa Order Service và Apache NiFi:

1. NiFi được phép đọc dữ liệu từ `order_db.payments`, `order_db.orders`, `order_db.order_items`.
2. NiFi không được UPDATE, INSERT, DELETE hoặc ALTER dữ liệu trong Order Database.
3. NiFi được phép ghi dữ liệu đồng bộ qua UPSERT vào `scentstation_reporting.transactions`.
4. NiFi không truy cập các bảng ngoài phạm vi đã thống nhất, trừ khi có thỏa thuận và Schema mới được phê duyệt.
5. NiFi không thay đổi nghiệp vụ, callback hoặc trạng thái của Order Service.
6. Order Database vẫn thuộc ownership của Order Service; Reporting Database thuộc ownership của Reporting Service.
7. Khi Schema thay đổi, team sở hữu nguồn phải thông báo trước, cung cấp migration/compatibility plan, update mapping và kiểm tra backward compatibility.
8. Việc thay đổi kiểu dữ liệu, khóa `reference`, quan hệ payment/order hoặc quy tắc `order_items.product_id` là breaking change nếu chưa có quy tắc chuyển tiếp.
9. Quyền truy cập mới chỉ được cấp sau khi phạm vi, mục đích và thời hạn sử dụng được duyệt.

## 11. Expected Deliverables and Evidence

| Kết quả | Nội dung cần thể hiện | Bằng chứng phù hợp |
|---|---|---|
| New NiFi-Based Reporting Architecture | Luồng Order DB → NiFi → Reporting DB và vai trò service. | Sơ đồ 1 trong tài liệu; cấu hình và chứng năng triển khai sau khi được phê duyệt. |
| Apache NiFi ETL Workflow | Extract, Transform, Load, Processor, Controller Services, failure/retry. | Sơ đồ 2; NiFi provenance và FlowFile statistics; Task 5/Task 6 nếu có. |
| Source-to-Target Data Mapping | Mapping payments/orders/order_items sang transactions. | Schema đã xác minh và bảng mapping; evidence của JOIN và test record. |
| Initial Load Design | Quy trình nạp lịch sử và chạy lại. | Log batch, record count, reconciliation report, provenance. |
| Incremental Synchronization Design | Marker/watermark, changed state, UPSERT, safe checkpoint. | Thiết kế marker/CDC đã xác nhận; provenance, overlap/reconciliation test. |
| Error Handling and Recovery Design | Retry, quarantine, restart, reprocess. | Failure queue, retry counters, error records, restart test. |
| Database Access Control Design | Permission matrix, dedicated account và Controller Services. | `SHOW GRANTS` trong môi trường kiểm thử, DBCP status, account separation evidence. |
| Internal Data Access Agreement | Quyền đọc source, không sửa nghiệp vụ, ownership và Schema change. | Xác nhận ký duyệt nội bộ hoặc tài liệu contract tương ứng. |

Hiện chưa có bằng chứng task này đã triển khai quyền Database hoặc migration cutover. Chỉ Task 5–6 cung cấp bằng chứng về luồng ETL thử nghiệm và kiểm thử cơ bản.

## 12. Implementation Status and Conclusion

### Những gì đang tồn tại

- Apache NiFi Docker environment phiên bản 2.4.0.
- Luồng ETL thử nghiệm đã được mô tả với `Extract-Payment-Data`, `Transform-Payment-Data`, `Load-Transaction-Data`.
- `OrderDB-Connection-Pool` và `ReportingDB-Connection-Pool` đã được ghi nhận trong tài liệu Task 5.
- `QueryDatabaseTableRecord` đọc `payments`.
- `PutDatabaseRecord` cấu hình UPSERT theo `reference`.
- Payment Kafka Outbox/Consumer vẫn tồn tại trong source code.
- Dispense Kafka và Machine Alert/Handoff vẫn tồn tại.

### Những gì đã được xác minh

- Schema `payments`, `orders`, `order_items` và `transactions`.
- `payments.reference` là PRIMARY KEY.
- `transactions.reference` là UNIQUE.
- Luồng payment hiện hữu: Outbox → Kafka → Reporting Consumer.
- Luồng Dispense và Machine Alert là luồng riêng và không thuộc phạm vi thay thế.
- Task 5 có kết quả kiểm thử cơ bản rằng hai database đều có 10 bản ghi và chạy lại không tăng trùng trong phạm vi thử nghiệm.

### Những gì là thiết kế đề xuất

- Full architecture thay Payment Kafka bằng JDBC/Database synchronization qua NiFi.
- Incremental synchronization bằng CDC, updated marker hoặc reconciliation.
- Dedicated account `nifi`.
- Failure/Retry/Quarantine flow.
- JOIN đầy đủ tới `orders` và quy tắc `order_items.product_id`.

### Những gì cần xác nhận trước triển khai

- Có hay không cột `updated_at` hoặc CDC/change tracking hợp lệ cho `payments`.
- Quy tắc xác định `product_id` khi đơn có nhiều dòng.
- Quy tắc làm tròn amount từ DECIMAL(19,4) sang DECIMAL(15,2).
- Quy tắc xử lý REFUNDED và các transition trạng thái terminal.
- Tần suất chạy, batch size, overlap window và retry limit.
- Phương án soát dữ liệu NiFi/Kafka trong cutover.
- Feature configuration tách Payment khỏi shared Kafka flag.
- Quy trình cấp database account và host restriction.
- Kế hoạch rollback về Payment Kafka.

### Kết luận

Apache NiFi có thể là đường đồng bộ Reporting Payment thay Payment Kafka trong tương lai, với điều kiện nguồn/đích và incremental key được xác nhận, UPSERT theo `reference` được kiểm chứng, scope fields được JOIN đúng và cơ chế error/recovery được triển khai.

Tài liệu Task 5–6 chỉ chứng minh luồng ETL cơ bản và một lần kiểm thử giới hạn. Tài liệu hiện tại phân biệt rõ **Design** và **Implementation**; không coi migration đã hoàn tất và không đề xuất vô hiệu hóa hoặc xóa Payment Outbox/Kafka Consumer trong phạm vi task này.

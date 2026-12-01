# OOP-218 – IMPLEMENT NIFI-BASED PAYMENT DATA AGGREGATION

## 1. Tổng quan

- **Tên Task:** Implement NiFi-Based Payment Data Aggregation.
- **Mục tiêu:** Hoàn thiện và rà soát cơ chế đồng bộ dữ liệu thanh toán từ `order_db` sang `scentstation_reporting` bằng Apache NiFi, thay cho việc Reporting Service phụ thuộc vào Payment Kafka Consumer.
- **Phạm vi triển khai:** Kiểm tra và hoàn thiện source code thuộc Order Service/Reporting Service trong phạm vi dữ liệu Payment, đồng thời cập nhật tài liệu Task 10. Không thay đổi Infrastructure, Docker Compose, flow runtime hoặc tài liệu Task 7–9.
- **Kết quả mong đợi:** Luồng `payments/orders/order_items → NiFi → transactions` hoạt động theo lịch, xử lý dữ liệu mới và dữ liệu thay đổi, ghi/upsert theo `reference` và không tạo bản ghi trùng.

## 2. Kiến trúc đồng bộ dữ liệu

```mermaid
flowchart LR
    P["order_db.payments"] --> N["Apache NiFi"]
    O["order_db.orders"] --> N
    I["order_db.order_items"] --> N
    N --> T["scentstation_reporting.transactions"]
```

- **Order Service:** Là nguồn nghiệp vụ chính cho Payment, Order và Order Item. Không thay đổi Order Service trong Task 10; Payment Outbox/Producer được giữ lại vì repository xác nhận các thành phần này thuộc kiến trúc Kafka hiện hữu và không chứng minh chỉ phục vụ Reporting.
- **Apache NiFi:** Là cơ chế chính đọc source database, JOIN dữ liệu liên quan, transform và upsert dữ liệu thanh toán.
- **Reporting Service:** Duy trì transaction entity, repository, service/controller; không còn phụ thuộc Kafka để nhận dữ liệu Payment từ Consumer cũ.
- **Kafka:** Không còn là cơ chế đồng bộ Reporting chính. Order Kafka Outbox/Producer được giữ nguyên. Reporting Payment Kafka Consumer và các class chỉ phục vụ nó đã được loại bỏ khỏi Reporting Service.

## 3. Process Group và các thành phần NiFi

Flow đã được ghi nhận trong flow export persisted:

| Thành phần | Vai trò |
|---|---|
| `ScentStation-ETL-Sync` | Process Group chứa luồng đồng bộ Payment. |
| `Extract-Payment-Data` | ExecuteSQLRecord; phục vụ initial load. |
| `Extract-Incremental-Payment-Data` | QueryDatabaseTableRecord; phục vụ incremental synchronization. |
| `Transform-Payment-Data` | UpdateRecord; chuẩn hóa dữ liệu trước ghi. |
| `Load-Transaction-Data` | PutDatabaseRecord; ghi/upsert vào Reporting. |
| `Save-ETL-Errors` | PutFile; lưu dữ liệu lỗi đã được cấu hình trong flow export. |
| `OrderDBCPConnectionPool` | Controller Service kết nối Order Database. |
| `ReportingDBCPConnectionPool` | Controller Service kết nối Reporting Database. |
| `ReportingJsonRecordSetWriter` | Record Writer cho luồng Reporting. |
| `ReportingJsonTreeReader` | Record Reader cho luồng Reporting. |

Thông tin trên được đọc từ `/opt/nifi/nifi-current/conf/flow.json.gz` của container NiFi đang chạy. `ScentStation-ETL-Sync` có `scheduledState=ENABLED` trong flow export. Đây không thay thế xác nhận trạng thái Running của từng Processor trên NiFi UI/API.

Các Controller Service và Processor không được tạo lại hoặc chỉnh sửa trong Task này.

## 4. Automatic Scheduling và Incremental Synchronization

Trong flow export persisted:

- `Extract-Incremental-Payment-Data` dùng `QueryDatabaseTableRecord`.
- `Maximum-value Columns = updated_at`.
- `schedulingPeriod = 5 min`.
- `concurrentlySchedulableTaskCount = 1`.
- Process Group có `scheduledState=ENABLED`.
- Các Processor phía sau tiếp tục xử lý dữ liệu nhận được khi luồng được Start.

Scheduling hiện tại không phải 1 minute như đề xuất demo ban đầu; luồng được cấu hình 5 phút trong flow export hiện hữu.

Kiểm tra live database xác nhận bảng `order_db.payments` có:

```text
updated_at DATETIME(6) NOT NULL
DEFAULT CURRENT_TIMESTAMP(6)
ON UPDATE CURRENT_TIMESTAMP(6)
```

Do đó dữ liệu mới và dữ liệu thay đổi có thể được phát hiện qua `updated_at`. Cột này không bắt buộc ghi vào bảng đích; `transactions` không có cột tương ứng.

Giới hạn xác minh:

- Không xác nhận được trạng thái Running trực tiếp của từng Processor qua NiFi API trong phiên kiểm tra.
- Không kiểm tra lịch chạy sau restart nếu chưa truy cập NiFi UI hoặc API có credential.
- Không có thay đổi flow runtime hoặc cấu hình NiFi được thực hiện bởi task này.

Người dùng vẫn cần xác nhận trên NiFi UI:

1. Process Group được Start.
2. `Extract-Incremental-Payment-Data`, `Transform-Payment-Data`, `Load-Transaction-Data` đang `Running`.
3. Controller Services đang `Enabled`.
4. Connection nối đúng hướng.
5. Queue không bị tồn đọng lâu.
6. Nhánh failure được kết nối tới `Save-ETL-Errors`.

Không cần chờ NiFi UI mở để timer-driven processor tự chạy khi service, Process Group và Processor đã được khởi động đúng.

## 5. Initial Load và Incremental Load

- `Extract-Payment-Data` là Processor `ExecuteSQLRecord` cho initial load.
- `Extract-Incremental-Payment-Data` là Processor `QueryDatabaseTableRecord` cho incremental synchronization.
- Incremental Processor dùng `Maximum-value Columns = updated_at`.
- Luồng transform và load tiếp tục xử lý khi Incremental Processor tạo ra FlowFile.
- Các Processor và Group không được bật/tắt trong Task này; trạng thái runtime hiện tại cần được xác nhận thêm trên UI nếu cần bằng chứng vận hành.

## 6. Data Mapping và UPSERT

Luồng nguồn được xây dựng từ:

- `payments`
- `orders`
- `order_items`

Mapping mục tiêu:

| Trường nguồn | Trường đích |
|---|---|
| `payments.reference` | `transactions.reference` |
| `payments.order_id` | `transactions.order_id` |
| `orders.tenant_id` | `transactions.tenant_id` |
| `orders.machine_id` | `transactions.machine_id` |
| `orders.slot_id` | `transactions.slot_id` |
| `order_items.product_id` | `transactions.product_id` |
| `payments.amount` | `transactions.amount` |
| `payments.currency` | `transactions.currency` |
| `payments.status` | `transactions.status` |
| `payments.created_at` | `transactions.created_at` |
| `payments.paid_at` | `transactions.paid_at` |

`reference` là Update Key cho `PutDatabaseRecord`. Statement Type là `UPSERT` theo flow export. Chạy lại ETL không tạo thêm dòng trùng nếu record có cùng reference.

Việc đổi amount hoặc status trong Payment được phát hiện qua `updated_at` ở lần chạy incremental tiếp theo. Record cùng reference sau đó được ghi đè/cập nhật dữ liệu hợp lệ thay vì tạo dòng mới.

## 7. Thay đổi source code

| File | Thay đổi | Lý do |
|---|---|---|
| `services/reporting-service/pom.xml` | Loại bỏ `spring-kafka`. | Sau rà soát, Reporting không còn class Kafka Consumer/Config/DLT nào dùng dependency này. |
| `services/reporting-service/src/main/resources/application.yml` | Loại bỏ cấu hình Kafka producer/consumer và `reporting.events.kafka`. | Loại bỏ cấu hình chỉ phục vụ Payment Kafka Consumer cũ khỏi Reporting. |
| `services/reporting-service/src/main/java/com/scentstation/reporting/service/TransactionService.java` | Cho phép cập nhật amount/currency cho bản ghi có cùng reference; tiếp tục bảo vệ created_at, order_id, scope, status, paid_at và giá trị hợp lệ. | Hỗ trợ đồng bộ dữ liệu khi Payment bị cập nhật thay vì từ chối mọi thay đổi amount/currency. |
| `services/reporting-service/src/test/java/com/scentstation/reporting/service/TransactionServiceTest.java` | Sửa test amount để xác minh amount được cập nhật. | Kiểm chứng Payment đổi amount. |

Các file sau đã được xóa vì chỉ phục vụ Payment Kafka Consumer/Reporting event cũ:

- `PaymentEventKafkaConsumer.java`
- `PaymentChangedEvent.java`
- `PaymentEventPayloadException.java`
- `PaymentEventKafkaConfig.java`
- `PaymentEventKafkaConsumerTest.java`

Không xóa Kafka Outbox/Producer trong Order Service. Không xóa API sync nội bộ của Reporting Service.

## 8. Rà soát Order Service và Reporting Service

### Order Service

- Payment Entity chứa các trường reference, amount, currency, status, created_at, paid_at.
- Live database có thêm `updated_at` với auto-update.
- Repository schema đã được đối chiếu; file `services/order-service/database/schema.sql` trong repository hiện không khai báo `updated_at`, trong khi live database có cột này. Task không thay đổi schema vì yêu cầu là giữ database hiện tại và chỉ sửa khi có vấn đề thực sự.
- Payment Outbox/Producer và publisher vẫn được giữ nguyên để không ảnh hưởng chức năng Kafka ngoài Reporting.

### Reporting Service

- `Transaction` có khóa duy nhất `reference`.
- `TransactionRepository` hỗ trợ tìm bản ghi bằng reference và pessimistic locking.
- `TransactionService` thực hiện tạo mới, replay idempotent và cập nhật dữ liệu hợp lệ.
- `TransactionController` và `TransactionSyncController` được giữ lại.
- `OrderPaymentSyncService` và `OrderPaymentClient` được giữ lại; không biến chúng thành cơ chế đồng bộ chính thay cho NiFi.

## 9. Error Handling

Flow export có processor `Save-ETL-Errors` kiểu `PutFile`. Việc lưu và kiểm tra dữ liệu lỗi cần được xác nhận thêm trên runtime:

- Mất kết nối Order Database: Processor có thể chuyển dữ liệu hoặc ghi lỗi theo Relationship được hỗ trợ; chưa có bằng chứng retry/backoff runtime.
- Mất kết nối Reporting Database: ghi đích cần được xem qua Queue/Failure và `Save-ETL-Errors`.
- Thiếu reference: record không hợp lệ không được ghi đích bằng UPSERT; chưa có kết quả runtime riêng.
- Không tìm thấy Order: record có thể mất quan hệ JOIN; chưa có quy tắc lưu lỗi riêng được xác minh.
- Không tìm thấy Product: cần quy tắc xử lý `order_items` đã được chốt để tránh nhân dòng.
- Lỗi transform/ghi: theo flow export cần theo dõi failure relationship và PutFile.

Không tự ý tuyên bố có retry nếu chưa xác minh cấu hình retry của từng Processor.

## 10. Kiểm thử source code

Đã chạy:

- Reporting `mvn clean test` bằng Java 25 với `-DargLine=-Dnet.bytebuddy.experimental=true`.
- Kết quả: 200 test, 0 failure, 0 error, 9 skipped.
- Reporting compile/package: thành công.
- Order Service `mvn test`: exit code `0`.
- Focused transaction test: 23 test passed.

Các test MySQL opt-in chưa được chạy vì environment `REPORTING_MYSQL_TEST_URL` không được cung cấp. Tuy nhiên kiểm tra live database đã được thực hiện trực tiếp bằng Docker container.

## 11. Kiểm thử thực tế Payment OOP-218

Dữ liệu đã được người dùng tạo và xác nhận:

- Reference: `OOP218-NEW-20261130-01`
- Order ID: `91713`
- Tenant: `1`
- Machine: `9101`
- Slot: `91004`
- Product: `91004`

Kết quả đọc live:

| Trường | Order Database | Reporting Database |
|---|---:|---:|
| reference | OOP218-NEW-20261130-01 | OOP218-NEW-20261130-01 |
| order_id | 91713 | 91713 |
| tenant_id | 1 | 1 |
| machine_id | 9101 | 9101 |
| slot_id | 91004 | 91004 |
| product_id | 91004 | 91004 |
| amount | 69000.0000 | 69000.00 |
| currency | VND | VND |
| status | PAID | PAID |
| created_at | 2026-11-30 16:49:08.830623 | 2026-11-30 16:49:09 |
| paid_at | 2026-11-30 16:54:18.580338 | 2026-11-30 16:54:19 |

Kết quả đối chiếu xác nhận:

- Payment mới PENDING đã được đồng bộ.
- Amount 68000 được cập nhật thành 69000.
- Status PENDING được cập nhật thành PAID.
- `paid_at` được đồng bộ đúng theo mức precision của bảng đích.
- Có đúng 1 dòng Reporting cho reference kiểm tra.
- Không phát hiện dòng trùng trong truy vấn reference của Payment kiểm tra.

Đây là kết quả kiểm thử ETL chạy thủ công trước đó. Bằng chứng này không chứng minh scheduling 5 phút đã thực sự được kiểm chứng trong một chu kỳ runtime sau restart.

## 12. Kiểm thử tự động Scheduling

Trạng thái hiện tại:

- **NiFi container:** Running.
- **Flow export:** tồn tại và chứa Process Group `ScentStation-ETL-Sync`.
- **Process Group:** `scheduledState=ENABLED`.
- **Incremental Processor:** `Extract-Incremental-Payment-Data`, lịch `5 min`, `Concurrent Tasks=1`, `Maximum-value Columns=updated_at`.
- **Load Processor:** `UPSERT`, Update Key `reference`.
- **Live data:** Payment và transaction mẫu khớp nhau.

Chưa xác minh trực tiếp từ UI/API:

- Từng Processor đang ở trạng thái `Running`.
- Service vẫn Enabled sau restart.
- Một Payment mới tự xuất hiện trong Reporting sau đúng chu kỳ mà không mở UI.
- Queue không tồn đọng và retry/failure hoạt động.
- Luồng được khôi phục Running sau khi container/NiFi restart.

Hạng mục Scheduling chỉ có thể được đánh dấu Completed sau khi quan sát hai chu kỳ thực tế trên NiFi UI/API và chụp bằng chứng.

## 13. Hình ảnh minh chứng

Các ảnh sau chỉ là danh sách cần chụp; task không tạo ảnh giả:

| Tên ảnh đề xuất | Nội dung cần thể hiện | Trạng thái |
|---|---|---|
| `OOP218_01_NiFi_Flow.png` | Process Group và các Processor. | Cần chụp |
| `OOP218_02_Automatic_Scheduling.png` | Scheduling Period `5 min`, Concurrent Tasks `1`, Processor Running. | Cần chụp |
| `OOP218_03_Incremental_Config.png` | `Maximum-value Columns=updated_at` và custom query/JOIN. | Cần chụp |
| `OOP218_04_Load_Upsert_Config.png` | `UPSERT`, Update Key `reference`, Connection pool. | Cần chụp |
| `OOP218_05_Source_Payment.png` | Dòng Payment ở bảng nguồn sau cập nhật. | Cần chụp |
| `OOP218_06_Target_Transaction.png` | Dòng Reporting sau amount/status update. | Cần chụp |
| `OOP218_07_Duplicate_Check.png` | Chỉ 1 dòng cho reference kiểm tra. | Cần chụp |
| `OOP218_08_Error_Relationship.png` | `Save-ETL-Errors` và relationship xử lý lỗi. | Cần chụp |

## 14. Trạng thái hoàn thành

| Hạng mục | Trạng thái | Ghi chú |
|---|---|---|
| Kiến trúc NiFi | COMPLETED | Luồng source → NiFi → reporting được xác nhận trong flow export và dữ liệu live. |
| Mapping Payment/Order/OrderItem | COMPLETED | Dữ liệu mẫu và các trường scope khớp database live. |
| UPSERT theo reference | COMPLETED | Dữ liệu live có 1 dòng reference và không phát hiện trùng. |
| Xử lý amount/status | COMPLETED | Amount 68000→69000 và PENDING→PAID đã được đối chiếu. |
| Loại bỏ Reporting Kafka Consumer | COMPLETED | Class, config, dependency và test chỉ phục vụ Consumer đã bị xóa/loại bỏ. |
| Source code compile/test | COMPLETED | Reporting và Order compile/test thành công theo phạm vi unit test. |
| Incremental bằng updated_at | PARTIALLY COMPLETED | Live database có updated_at và flow export cấu hình Maximum-value Columns; chưa xác nhận state/chu kỳ runtime. |
| Automatic Scheduling 5 phút | PARTIALLY COMPLETED | Scheduling đã có trong flow export; cần xác nhận Processor Running và chu kỳ sau restart. |
| Error Handling runtime | PARTIALLY COMPLETED | Có Save-ETL-Errors trong flow export; chưa kiểm thử retry/failure live. |
| Hình ảnh minh chứng | NOT COMPLETED | Ảnh thực tế chưa có trong repository. |

## 15. Kết luận

OOP-218 hiện ở mức **PARTIALLY COMPLETED**. Source code Reporting đã loại bỏ Payment Kafka Consumer và hỗ trợ cập nhật amount/currency theo reference. Luồng NiFi persisted có Process Group được enable, incremental Processor dùng `updated_at` mỗi 5 phút, và Load Processor dùng UPSERT theo `reference`.

Dữ liệu kiểm thử `OOP218-NEW-20261130-01` đã được xác nhận khớp ở source và target sau khi cập nhật amount và status.

Những phần còn thiếu là xác nhận processor Running, chu kỳ scheduling sau restart, retry/failure runtime và ảnh minh chứng. Không có kết luận Production Ready hoặc tự động hoàn toàn cho tới khi các hạng mục runtime này được xác nhận.

# TASK 9 – CONFIGURE NIFI PRODUCTION DATA FLOW

## 1. Tổng quan

- **Tên Task:** Configure NiFi Production Data Flow.
- **Mục tiêu:** Hoàn thiện và kiểm tra Process Group, Controller Service, Processor, Relationship, xử lý lỗi và lịch chạy để chuẩn bị luồng ETL Reporting của ScentStation.
- **Phạm vi:** Đối chiếu hiện trạng được ghi trong repository, xác định phần đã được ghi nhận và phần cần cấu hình/kiểm chứng thêm. Tài liệu này không thay đổi cấu hình NiFi hoặc triển khai flow.
- **Kết quả mong đợi:** Có một luồng lấy dữ liệu Payment, bổ sung dữ liệu Order và Order Items theo mapping đã duyệt, chuẩn hóa và ghi vào Reporting Database; có xử lý rõ ràng cho thành công, thất bại và dữ liệu cần điều tra.

**Quy ước trạng thái trong tài liệu**

- **Đã xác minh từ repository:** Có bằng chứng trong schema, cấu hình được quản lý phiên bản hoặc tệp khác của dự án.
- **Đã ghi nhận trong tài liệu trước:** Một tài liệu Task trước mô tả kết quả đã thực hiện; repository hiện tại không có flow export để kiểm tra trực tiếp trạng thái NiFi đang chạy.
- **Đề xuất:** Phương án cần được xem xét/cấu hình, chưa được xem là hiện trạng.
- **Chưa xác minh:** Không có bằng chứng đủ để khẳng định cấu hình hoặc kết quả.

## 2. Cấu hình hiện hành trong repository (2026-12-07)

`infra/nifi/provision-payment-reporting.ps1` là cấu hình NiFi có thể tái áp
dụng hiện tại. Script ưu tiên Process Group `ScentStation-ETL-Sync`, tái sử
dụng `ScentStation-Payment-Reporting` nếu chỉ group lịch sử đó tồn tại, và
chỉ tạo group đích nếu không tìm thấy group nào. Không có NiFi API/runtime
đang hoạt động để xác nhận flow hoặc áp dụng cấu hình trong lần cập nhật này.

### Processor, lịch chạy và Controller Services

| Processor | Cấu hình trong script | Run Schedule |
|---|---|---|
| `Extract-Incremental-Payment-Data` (`QueryDatabaseTableRecord`) | Custom SQL JOIN `payments`, `orders`, `order_items`; Maximum-value Column `updated_at_watermark`; start at beginning; single task | Trước: mặc định của script là `3 min` (Task 11 lịch sử ghi 5 min). Sau: `3 mins`. |
| `Load-Transaction-Data` (`PutDatabaseRecord`) | UPSERT vào `transactions`, Update Key `reference`; source field không có ở đích được bỏ qua | `0 sec`, xử lý khi có FlowFile |
| `Save-ETL-Errors` (`PutFile`) | Lưu FlowFile lỗi ở thư mục error state | `0 sec`, xử lý khi có FlowFile |

`TIMER_DRIVEN` được dùng cho Processor; chỉ Extract được poll 3 phút/lần.
Load và error handling không bị đặt lịch chờ 3 phút. Script không tạo một
Processor `Transform-Payment-Data` riêng: phép chọn trường, JOIN, tổng hợp và
chuẩn hóa dữ liệu nằm trong SQL projection của Extract. Đây là Transform trong
luồng ETL về mặt dữ liệu; không khẳng định runtime hiện có một Processor
Transform độc lập.

Controller Services trong cấu hình hiện hành:

- `OrderDBConnectionPool` — `DBCPConnectionPool`, đọc Order DB.
- `ReportingDBConnectionPool` — `DBCPConnectionPool`, ghi Reporting DB.
- `MySQLDialect` — database dialect.
- `PaymentAvroWriter` và `PaymentAvroReader` — record writer/reader cho luồng.

Tên trong script khác tên ở một số task lịch sử (`OrderDBCPConnectionPool`,
`ReportingDBCPConnectionPool`). Provisioner giữ và dùng lại tên hiện tại trong
script, không tạo pool thứ hai chỉ vì tên khác.

### SQL Extract hiện tại

NiFi `QueryDatabaseTableRecord` nhận Custom Query dưới đây (không có `ORDER
BY`; processor bọc truy vấn và áp watermark của nó):

```sql
SELECT
    p.reference AS reference,
    CAST(p.order_id AS CHAR) AS order_id,
    CASE
        WHEN o.tenant_id REGEXP '^[0-9]+$' THEN CAST(o.tenant_id AS UNSIGNED)
        ELSE NULL
    END AS tenant_id,
    CASE
        WHEN o.machine_id REGEXP '^[0-9]+$' THEN CAST(o.machine_id AS UNSIGNED)
        ELSE NULL
    END AS machine_id,
    CASE
        WHEN o.slot_id REGEXP '^[0-9]+$' THEN CAST(o.slot_id AS UNSIGNED)
        ELSE NULL
    END AS slot_id,
    MIN(oi.product_id) AS product_id,
    CAST(p.amount AS DECIMAL(15, 2)) AS amount,
    UPPER(TRIM(p.currency)) AS currency,
    UPPER(TRIM(p.status)) AS status,
    p.created_at AS created_at,
    p.paid_at AS paid_at,
    p.updated_at AS updated_at,
    CONCAT(DATE_FORMAT(p.updated_at, '%Y%m%d%H%i%s%f'), '|', p.reference) AS updated_at_watermark
FROM payments p
JOIN orders o ON o.id = p.order_id
LEFT JOIN order_items oi ON oi.order_id = o.id
GROUP BY
    p.reference, p.order_id, o.tenant_id, o.machine_id, o.slot_id,
    p.amount, p.currency, p.status, p.created_at, p.paid_at, p.updated_at
```

Trường được extract: `reference`, `order_id`, `tenant_id`, `machine_id`,
`slot_id`, `product_id`, `amount`, `currency`, `status`, `created_at`,
`paid_at`, `updated_at`; `updated_at_watermark` là trường nội bộ. `MIN(product_id)`
giữ quy tắc một transaction cho mỗi payment, giống projection cũ. `order_id`
được cast sang chuỗi và `amount` sang `DECIMAL(15,2)` để khớp Reporting schema;
tenant/machine/slot giữ quy tắc chỉ nhận ID số, nếu không thì `NULL`. Currency
và status được trim/uppercase theo projection cũ.

Watermark lấy thời gian microsecond từ `payments.updated_at`, nối với
`payments.reference` để sắp thứ tự ổn định khi nhiều payments có cùng
timestamp. NiFi lưu giá trị maximum trong Processor state; lần đầu đọc từ đầu.
Nguồn lỗi kết nối được QueryDatabaseTableRecord log/yield và không có
`failure` relationship; nhánh `Save-ETL-Errors` nhận lỗi từ Load (`failure` /
`retry`), không phải lỗi polling nguồn. Lỗi Load được giữ dưới dạng FlowFile
để xem xét/replay thủ công; cấu hình hiện tại không tự replay các file đó.

`Reporting transactions` có `reference VARCHAR(100)`, `order_id VARCHAR(100)`,
tenant/machine/slot `VARCHAR(100)`, `product_id BIGINT`, `amount DECIMAL(15,2)`,
currency `VARCHAR(10)`, status `VARCHAR(30)`, `created_at DATETIME`, và
`paid_at DATETIME`. Đích không có `updated_at`, vì vậy field này chỉ phục vụ
watermark; `PutDatabaseRecord` bỏ các field không có cột đích. Cập nhật state,
chi tiết SQL, connector và kết quả ở trên được kiểm tra từ repository; chưa
được thực thi/xác minh bằng NiFi runtime.

Các mục tiếp theo là ghi nhận lịch sử của Task 9, không phải trạng thái live
hiện tại. Chúng được giữ để bảo toàn bằng chứng/diễn tiến cũ; khi mâu thuẫn,
ưu tiên cấu hình nguồn tại `infra/nifi/provision-payment-reporting.ps1` và
mục hiện hành ở trên.

## 3. Môi trường NiFi hiện có (ghi nhận lịch sử)

| Thành phần | Thông tin | Trạng thái bằng chứng |
|---|---|---|
| Apache NiFi | Phiên bản `2.4.0`; Compose dùng image `scentstation/nifi:2.4.0-mysql`, build dựa trên image NiFi `2.4.0`. | Phiên bản được xác minh trong `infra/nifi/docker-compose.yml` và tài liệu Task 2. Trạng thái container hiện tại chưa được kiểm tra trong Task này. |
| Process Group | `ScentStation-ETL-Sync`. | Tên được ghi trong tài liệu Task 4–5; chưa có flow export để xác nhận trạng thái hiện tại trên NiFi. |
| Database nguồn | `order_db`. | Được xác minh qua schema Order Service và tài liệu dự án. |
| Database đích | `scentstation_reporting`. | Được xác minh qua schema Reporting Service và tài liệu dự án. |
| Bảng nguồn | `payments`, `orders`, `order_items`. | Được khai báo trong `services/order-service/database/schema.sql`. |
| Bảng đích | `transactions`. | Được khai báo trong `services/reporting-service/src/main/resources/schema.sql`. |
| MySQL / JDBC | MySQL `8.4`, MySQL Connector/J `8.4.0` được ghi trong tài liệu Task 5; script kiểm tra NiFi xác nhận sự hiện diện của JAR JDBC và kết nối network backend khi được chạy. | Tài liệu và script hiện có; script không kiểm tra Processor, Controller Service hoặc flow. Kết quả chạy script trong thời điểm lập tài liệu này chưa được xác minh. |

Repository cho thấy NiFi có môi trường chạy và JDBC driver, nhưng flow NiFi chưa được tự động quản lý phiên bản/cấp phát từ repository. Việc lưu flow trong volume hoặc trạng thái trực tiếp trên một NiFi đang chạy không thể xác nhận chỉ từ các tệp được kiểm tra.

## 3. Cấu hình Controller Services

Tài liệu Task 3 và Task 5 sử dụng tên `OrderDB-Connection-Pool` và `ReportingDB-Connection-Pool`. Tên `OrderDBCPConnectionPool` và `ReportingDBCPConnectionPool` được nêu trong yêu cầu Task 9, nhưng không tìm thấy định nghĩa runtime hoặc flow export chứng minh đây là tên hiện hành. Cần kiểm tra tên trong NiFi trước khi cấu hình; **không tạo dịch vụ trùng lặp** nếu pool tương ứng đã tồn tại.

| Controller Service | Vai trò và đối tượng sử dụng | Trạng thái theo repository | Tái sử dụng và điểm cần kiểm tra |
|---|---|---|---|
| `OrderDBCPConnectionPool` — tên theo yêu cầu Task 9; tài liệu Task 3–5 ghi `OrderDB-Connection-Pool` | Cấp kết nối JDBC tới `order_db` cho bước đọc dữ liệu. | Task 5 ghi nhận `OrderDB-Connection-Pool` loại `DBCPConnectionPool` ở trạng thái `Enabled`; không có flow export để xác nhận trạng thái runtime hoặc xác nhận hai tên là cùng một service. | Kiểm tra service đang có trong NiFi, database URL, driver class, vị trí driver, tài khoản tối thiểu cần thiết, Validation Query và Verify. Dùng lại service tương ứng; không tạo pool thứ hai chỉ vì khác cách đặt tên trong tài liệu. Không đưa mật khẩu vào tài liệu hoặc ảnh. |
| `ReportingDBCPConnectionPool` — tên theo yêu cầu Task 9; tài liệu Task 3–5 ghi `ReportingDB-Connection-Pool` | Cấp kết nối tới `scentstation_reporting` cho bước ghi bảng `transactions`. | Task 5 ghi nhận `ReportingDB-Connection-Pool` loại `DBCPConnectionPool` ở trạng thái `Enabled`; chưa xác nhận trạng thái hiện tại. | Kiểm tra service tồn tại, URL/driver, quyền ghi đúng phạm vi, Validation Query và Verify. Tái sử dụng service hiện có nếu khớp; không tạo bản sao. Dùng cơ chế cấp secret phù hợp môi trường, không ghi thông tin xác thực vào flow/tài liệu công khai. |
| `Order-JSON-Reader` | Đọc JSON record cho bước chuyển đổi. | Task 4 ghi loại `JsonTreeReader`, Schema Access Strategy `Infer Schema`; Task 5 ghi nhận đã `Enabled`. Các giá trị cấu hình và trạng thái live chưa được xác minh bằng flow export. | Kiểm tra service đang được tham chiếu bởi Processor chuyển đổi; xác minh schema inference có ổn định với dữ liệu thực tế và xử lý được trường nullable, kiểu số và thời gian. |
| `Order-JSON-Writer` | Tuần tự hóa record giữa các bước ETL; Task 5 ghi nhận dùng tại bước đọc và bước chuyển đổi. | Task 4 ghi loại `JsonRecordSetWriter`, kế thừa record schema và không ghi schema vào JSON; Task 5 ghi nhận đã `Enabled`. Cấu hình runtime chưa được xác nhận. | Kiểm tra service đang được tham chiếu, schema đầu ra, định dạng kiểu thời gian/decimal và sự tương thích với Reader cùng Processor ghi database. |

Tài liệu Task 3 cung cấp các giá trị kết nối mẫu cho môi trường phát triển, không chứng minh kết nối Production. Cần xác nhận URL, quyền tài khoản và nguồn secret theo môi trường trước khi chạy thật; không sao chép mật khẩu hoặc giá trị secret vào Jira.

## 4. Kiến trúc Process Group

Tài liệu Task 5 ghi nhận một flow thử nghiệm gồm ba Processor: `Extract-Payment-Data` (`QueryDatabaseTableRecord`), `Transform-Payment-Data` (`UpdateRecord`) và `Load-Transaction-Data` (`PutDatabaseRecord`). Hai Connection `success` đã được mô tả. Tuy nhiên, flow export không có trong repository và trạng thái runtime hiện tại chưa được kiểm tra độc lập.

Flow được ghi nhận hiện chỉ nêu `payments` làm nguồn. Việc JOIN `orders` và `order_items`, nhánh lỗi, retry và nơi lưu dữ liệu lỗi là yêu cầu/thiết kế cần hoàn thiện, không phải cấu hình đã được xác nhận.

```mermaid
flowchart LR
    P["order_db.payments"] --> E["Extract-Payment-Data<br/>QueryDatabaseTableRecord"]
    E -->|success đã được ghi nhận| T["Transform-Payment-Data<br/>UpdateRecord"]
    T -->|success đã được ghi nhận| L["Load-Transaction-Data<br/>PutDatabaseRecord"]
    L --> R["scentstation_reporting.transactions"]

    O["order_db.orders"] -.->|JOIN theo payments.order_id = orders.id; đề xuất| J["Bổ sung dữ liệu Order<br/>và Order Items<br/>Đề xuất"]
    I["order_db.order_items"] -.->|JOIN theo orders.id = order_items.order_id; product_id chưa chốt| J
    E -.->|Làm giàu dữ liệu nếu được cấu hình| J
    J -.->|Đầu vào dự kiến| T

    E -.->|Nhánh lỗi đề xuất; Relationship chưa xác minh| X["Phân loại / lưu dữ liệu lỗi<br/>Đề xuất; chưa xác nhận Processor"]
    T -.->|Nhánh lỗi đề xuất; Relationship chưa xác minh| X
    L -.->|Nhánh lỗi đề xuất; Relationship chưa xác minh| X
```

Sơ đồ phân biệt đường `success` được tài liệu Task 5 ghi nhận với JOIN và Error Handling đang ở mức đề xuất. Đường chấm không khẳng định các Connection hoặc Relationship đó đã tồn tại trong NiFi.

## 5. Cấu hình Processor

| Bước | Cấu hình được tài liệu trước ghi nhận | Còn cần xác minh/hoàn thiện |
|---|---|---|
| Đọc Payment | `Extract-Payment-Data`, loại `QueryDatabaseTableRecord`, đọc `order_db.payments`, dùng `OrderDB-Connection-Pool` và `Order-JSON-Writer`. Task 5 ghi `Maximum-value Columns` để trống. Đây là nội dung đã ghi nhận trong tài liệu Task 5, không phải cấu hình live được kiểm tra ở Task 9. | Xác nhận Processor còn tồn tại, trạng thái, table/schema, cấu hình lịch và giới hạn. Tài liệu Task 5 cho biết để trống cột giá trị lớn nhất sẽ đọc lại toàn bộ bảng mỗi lần chạy; cần đánh giá tải và chiến lược xử lý cập nhật trạng thái. |
| Lấy Order và Order Items | Schema xác nhận quan hệ khóa: `payments.order_id` tham chiếu `orders.id`; `order_items.order_id` tham chiếu `orders.id`. | Chưa có bằng chứng Processor hoặc cấu hình JOIN đang chạy. Chốt truy vấn/chiến lược lấy dữ liệu, xử lý đơn không có item, nhiều item và hiệu năng trước khi cấu hình. Không giả định `product_id` có thể chọn tùy ý. |
| Chuyển đổi | `Transform-Payment-Data`, loại `UpdateRecord`; Task 5 ghi `Order-JSON-Reader`, `Order-JSON-Writer`, Replacement Value Strategy `Literal Value` và chuẩn hóa `/status` bằng `${field.value:toUpper()}`. | Kiểm tra quy tắc và kiểu dữ liệu thực tế. Chưa có bằng chứng flow export cho thấy đã chuyển `order_id` sang chuỗi, chuyển đổi currency, làm tròn amount hoặc bổ sung trường JOIN. |
| Ghi Reporting | `Load-Transaction-Data`, loại `PutDatabaseRecord`, đích `scentstation_reporting.transactions`; Task 5 ghi `UPSERT`, Update Keys `reference`, `Translate Field Names = false`, `Unmatched Field Behavior = Ignore Unmatched Fields`. | Task 5 mô tả mapping các trường payment cơ bản; chưa chứng minh flow runtime hiện tại. Cần kiểm tra mapping các trường JOIN, xử lý sai precision, field bắt buộc và kết quả ghi trước khi chấp nhận triển khai. |

Không có căn cứ trong repository để khẳng định đã cấu hình thêm Processor riêng cho JOIN, kiểm tra schema, retry, quarantine hoặc ghi lỗi. Không đặt tên Processor mới trong tài liệu này.

## 6. Database Mapping

Schema được đối chiếu từ `services/order-service/database/schema.sql` và `services/reporting-service/src/main/resources/schema.sql`. Bảng `transactions` có các cột `reference`, `order_id`, `tenant_id`, `machine_id`, `slot_id`, `product_id`, `amount`, `currency`, `status`, `created_at` và `paid_at`; `reference` là duy nhất. Trường `updated_at` không có trong schema `payments` hoặc `transactions`.

| Bảng/cột nguồn | Bảng/cột đích | Mapping hoặc xử lý cần xem xét | Trạng thái |
|---|---|---|---|
| `payments.reference` | `transactions.reference` | Ánh xạ trực tiếp; `payments.reference` là khóa chính và `transactions.reference` là duy nhất. Task 5 ghi `reference` là Update Key cho `UPSERT`. | Mapping cơ bản được ghi trong Task 5; chưa kiểm tra cấu hình live. |
| `payments.order_id` | `transactions.order_id` | Nguồn là `BIGINT`, đích là `VARCHAR(100)`; cần chuyển đổi biểu diễn sang chuỗi, không chỉ dựa vào ép kiểu ngầm. | Chưa có bằng chứng Task 5 đã cấu hình chuyển đổi kiểu. |
| `orders.tenant_id` | `transactions.tenant_id` | JOIN `payments.order_id = orders.id`; giữ nguyên định danh tenant theo schema. | Quan hệ schema xác minh; JOIN trong flow chưa xác minh. |
| `orders.machine_id` | `transactions.machine_id` | JOIN theo `orders.id` tương ứng với `payments.order_id`. | Quan hệ schema xác minh; JOIN trong flow chưa xác minh. |
| `orders.slot_id` | `transactions.slot_id` | JOIN theo `orders.id` tương ứng với `payments.order_id`. | Quan hệ schema xác minh; JOIN trong flow chưa xác minh. |
| `order_items.product_id` | `transactions.product_id` | Cần JOIN `orders.id = order_items.order_id`. Một order có thể có nhiều `order_items`, trong khi một transaction chỉ có một `product_id`; phải thống nhất quy tắc chọn/biểu diễn trước khi map. | Chưa có quy tắc nghiệp vụ hoặc cấu hình được xác minh. |
| `payments.amount` | `transactions.amount` | Nguồn `DECIMAL(19,4)`, đích `DECIMAL(15,2)`. Cần quyết định và kiểm thử quy tắc precision/rounding; không tự làm tròn hoặc cắt giá trị. | Task 5 ghi ánh xạ cơ bản; độ chính xác và quy tắc chuyển đổi chưa xác minh. |
| `payments.currency` | `transactions.currency` | Nguồn `CHAR(3)`, đích `VARCHAR(10)`. Có thể giữ giá trị; chuẩn hóa chữ hoa/trim chỉ thực hiện khi có quy tắc được duyệt. | Chưa xác minh chuyển đổi trong Processor. |
| `payments.status` | `transactions.status` | Nguồn `VARCHAR(32)`, đích `VARCHAR(30)`. Task 5 ghi chuyển `status` sang chữ hoa. Cần kiểm tra giá trị hợp lệ và trạng thái dài hơn giới hạn đích. | Chuẩn hóa chữ hoa được ghi trong Task 5; chưa kiểm tra flow live và mọi giá trị. |
| `payments.created_at` | `transactions.created_at` | Nguồn `DATETIME(6)`, đích `DATETIME`; cần xác nhận cách xử lý precision thời gian và timezone. | Task 5 ghi mapping; xử lý precision/timezone chưa xác minh. |
| `payments.paid_at` | `transactions.paid_at` | Có thể `NULL`; bảo toàn điều kiện nghiệp vụ, đặc biệt với trạng thái đã thanh toán. | Task 5 ghi mapping; chưa có kiểm thử đủ các trạng thái. |
| `payments.updated_at` | — | Không có cột `updated_at` trong bảng `payments`; `orders.updated_at` không tự chứng minh một thay đổi payment đã được ghi nhận. | Đã xác minh không có `payments.updated_at`; không dùng watermark này nếu chưa có thiết kế khác. |

**Quan hệ JOIN theo schema**

1. `payments.order_id = orders.id`. Schema khai báo `payments.order_id` duy nhất và có khóa ngoại tới `orders.id`.
2. `orders.id = order_items.order_id`. Schema khai báo khóa ngoại; một order có thể có nhiều order item.
3. JOIN `order_items` có thể nhân số dòng payment khi một order có nhiều item. Nếu đích vẫn là một dòng cho mỗi `payments.reference`, cần quy định rõ cách tổng hợp/chọn `product_id` hoặc xác định lại mô hình đích. Không được âm thầm loại bỏ item hoặc ghi lặp một `reference`.
4. `payments.qr_payload` và `payments.expires_at` không có cột tương ứng trong `transactions`; không đưa các trường này vào đích nếu chưa được phê duyệt. `transactions.id` do database đích sinh, không map từ `orders.id`.

Mapping ở trên là đối chiếu schema và mô tả cách xử lý cần xác nhận; ngoại trừ mapping cơ bản được Task 5 ghi nhận, không khẳng định JOIN hay toàn bộ mapping đã được triển khai.

## 7. Relationship và xử lý lỗi

| Nhóm xử lý | Bằng chứng hiện có | Việc cần làm |
|---|---|---|
| `success` | Task 5 ghi nhận hai Connection: `Extract-Payment-Data` → `Transform-Payment-Data` và `Transform-Payment-Data` → `Load-Transaction-Data`, cùng Relationship `success`. | Kiểm tra Connection và trạng thái hiện tại trên NiFi; xác nhận dữ liệu tới đích thay vì chỉ dựa vào thống kê FlowFile. |
| `failure` | Task 5 ghi rõ không triển khai nhánh `failure` riêng. Không có bằng chứng Connection xử lý lỗi hiện hữu trong repository. | Kiểm tra từng Processor hỗ trợ Relationship nào và kết nối nào chưa được xử lý. Chỉ mô tả Relationship thực sự có ở Processor tương ứng. |
| Lỗi kết nối nguồn/đích | Chưa có bằng chứng kiểm thử lỗi kết nối trong Task 5–6. | Đề xuất phân loại lỗi kết nối tạm thời; dùng retry có giới hạn và backoff sau khi xác minh khả năng của Processor cùng quy trình vận hành. Không xác nhận cơ chế này đã có. |
| Lỗi truy vấn/JOIN hoặc chuyển đổi | Chưa có nhánh cách ly lỗi được xác nhận. | Đề xuất tách record lỗi schema/kiểu dữ liệu khỏi record có thể tiếp tục; lưu ngữ cảnh tối thiểu phục vụ điều tra, không ghi secret hoặc dữ liệu không cần thiết vào log. |
| Lỗi ghi database | Chưa có bằng chứng nhánh ghi lỗi hoặc replay. | Đề xuất giữ record thất bại để xử lý lại sau khi sửa nguyên nhân; chỉ xác nhận thành công sau khi có bằng chứng ghi tại đích. |
| Lưu dữ liệu lỗi | Không tìm thấy cấu hình hoặc ảnh minh chứng về nơi lưu lỗi. | Thiết kế vùng lỗi/queue, quyền truy cập, thời hạn lưu, khả năng replay và cảnh báo trước khi triển khai. Không chỉ định Processor cụ thể khi chưa xác minh. |
| Retry | Task 5 và Task 6 không xác nhận cơ chế retry của NiFi. | Đề xuất retry có giới hạn cho lỗi tạm thời; không retry vô hạn dữ liệu không hợp lệ. Không giả định mọi Processor có Relationship `retry`; kiểm tra khả năng và Relationship của từng Processor trước khi cấu hình. |

## 8. Scheduling và quản lý dữ liệu

| Thuộc tính | Tình trạng xác minh | Khuyến nghị/điểm cần chốt |
|---|---|---|
| Scheduling Strategy | Chưa có flow export hoặc ảnh cấu hình. | Chọn chiến lược chạy theo nhu cầu đồng bộ và tải MySQL; ghi rõ sau khi cấu hình thực tế được kiểm tra. |
| Run Schedule | Chưa xác minh. | Chốt chu kỳ, múi giờ và cửa sổ vận hành; tránh đặt tần suất trước khi đánh giá tải nguồn/đích. |
| Concurrent Tasks | Chưa xác minh. | Bắt đầu ở mức thận trọng; kiểm thử tải và thứ tự xử lý trước khi tăng song song. |
| Batch Size / giới hạn dữ liệu | Chưa xác minh. | Chốt kích thước batch, giới hạn truy vấn và thời gian chạy dựa trên dữ liệu thực tế. |
| Back Pressure | Chưa xác minh. | Cấu hình ngưỡng queue phù hợp với bộ nhớ, dung lượng lưu trữ và khả năng phục hồi; cần có giám sát backlog. |
| Queue Management | Task 5 ghi hai Queue success có 0 FlowFiles sau lần kiểm thử được báo cáo; đây không phải bằng chứng ngưỡng hay chính sách queue đã được cấu hình. | Kiểm tra dung lượng, thời gian lưu, hành vi khi đầy và cách xử lý FlowFile tồn đọng. |
| Tránh xử lý trùng | Task 5 ghi `UPSERT` với Update Keys `reference`; trong lần kiểm thử được báo cáo, nguồn và đích đều có 10 dòng, truy vấn duplicate trả `Empty set`, và lần chạy sau không làm tăng tổng số dòng. | Đây là kết quả giới hạn được ghi trong Task 5, chưa xác nhận các tình huống cạnh tranh, cập nhật cũ hoặc mọi loại dữ liệu. Kiểm tra lại khóa duy nhất và idempotency trước khi vận hành. |
| Incremental / watermark | Task 5 ghi `Maximum-value Columns` để trống, nghĩa là đọc lại toàn bộ `payments` mỗi lần chạy theo mô tả của tài liệu đó. Schema `payments` không có `updated_at`. | Không dùng `orders.updated_at` để suy ra thay đổi Payment nếu chưa chứng minh quan hệ nghiệp vụ. Chọn phương án change tracking được duyệt hoặc full scan có giới hạn và đối soát. |
| UPSERT | Được ghi nhận trong Task 5 với khóa `reference`; flow runtime chưa được kiểm tra. | Kiểm thử cập nhật bản ghi hiện hữu, trạng thái thay đổi, amount precision và xung đột dữ liệu. Không cho phép NiFi và cơ chế đồng bộ khác cùng ghi dữ liệu nếu chưa có quyết định cutover. |

## 9. Thực thi và xác minh

Repository có script `infra/nifi/verify.ps1`. Nội dung script chỉ kiểm tra container NiFi đang chạy, JAR JDBC đọc được và container tham gia network `scentstation-backend`; script không kiểm tra flow, Controller Service, Processor, Relationship hoặc dữ liệu Reporting.

Task 5 ghi nhận đã Verify ba Processor, Start chúng, quan sát trạng thái `Running` và hai Queue về `0`; tài liệu cũng báo cáo 10 dòng nguồn/đích và không có duplicate trong lần kiểm thử nêu ở Task 5. Đây là kết quả được ghi trong tài liệu trước, không phải kiểm thử được chạy lại hoặc trạng thái NiFi live được xác minh trong Task 9.

| Bước kiểm tra | Cách thực hiện | Trạng thái tại Task 9 |
|---|---|---|
| 1. Controller Services | Kiểm tra service tồn tại, loại, trạng thái `Enabled`, tham chiếu từ Processor và chạy Verify cho từng kết nối. | **Not Verified** trong Task 9; Task 5 trước đây ghi nhận các service đã `Enabled`. |
| 2. Processor | Kiểm tra Processor tồn tại, hợp lệ, trạng thái, thuộc tính quan trọng, lịch và Relationship chưa nối. | **Not Verified** trong Task 9; Task 5 trước đây ghi cả ba Processor `Running` và Verify thành công. |
| 3. Luồng success | Chạy dữ liệu thử có kiểm soát, đối chiếu từng Connection/queue và kiểm tra record đích. | **Not Verified** trong Task 9; Task 5 ghi nhận luồng success đã chạy trong một lần thử. |
| 4. Luồng failure | Tạo lỗi có kiểm soát riêng cho kết nối, dữ liệu chuyển đổi và ghi đích; xác nhận record được giữ/lưu đúng nhánh và replay được. | **Pending**; Task 5 ghi chưa có nhánh failure riêng, chưa kiểm thử tình huống lỗi. |
| 5. Dữ liệu Reporting | Truy vấn `transactions`, đối chiếu `reference`, mapping và các giá trị đích với dữ liệu nguồn. | Kết quả giới hạn trong Task 5 được báo cáo; xác minh lại sau khi hoàn thiện mapping là **Pending**. |
| 6. Số lượng và duplicate | Đối chiếu số lượng theo phạm vi batch, kiểm tra `reference` trùng và chạy lại cùng dữ liệu. | Task 5 báo cáo 10 dòng ở mỗi phía và truy vấn duplicate `Empty set`; kết quả đó chưa xác nhận mọi trường hợp. Kiểm tra lại cho flow mới là **Pending**. |

Không có kiểm thử mới được thực hiện khi lập tài liệu này. Không xem các bước chưa chạy là Passed.

## 10. Ảnh minh chứng

Không tìm thấy ảnh PNG/JPG trong `docs/nifi/` tại thời điểm kiểm tra. Tất cả ảnh dưới đây ở trạng thái **Planned**; tên là tên tệp dự kiến, không phải tên ảnh đã tồn tại.

| Tên ảnh đề xuất | Nội dung cần thể hiện | Mục đích | Trạng thái |
|---|---|---|---|
| `T9_01_Process_Group_Overview.png` | Canvas của `ScentStation-ETL-Sync`, Processor và các Connection thực tế. | Minh chứng cấu trúc flow hiện hành. | Planned |
| `T9_02_Controller_Services.png` | Danh sách Controller Service, loại và trạng thái; che thông tin nhạy cảm. | Minh chứng pool/Reader/Writer được kiểm tra. | Planned |
| `T9_03_Payment_Extract_Configuration.png` | Cấu hình Processor đọc `payments`, bao gồm nguồn và giới hạn/scheduling liên quan. | Minh chứng bước Extract. | Planned |
| `T9_04_Order_OrderItems_Enrichment.png` | Cấu hình thực tế lấy `orders`/`order_items`, quan hệ JOIN và quy tắc `product_id`. | Minh chứng bước làm giàu dữ liệu đã được xác nhận. | Planned |
| `T9_05_Transform_Configuration.png` | Cấu hình chuyển đổi và các trường được chuẩn hóa. | Minh chứng mapping/validation. | Planned |
| `T9_06_Reporting_Load_Configuration.png` | Cấu hình ghi `transactions`, khóa `reference` và kiểu ghi. | Minh chứng bước Load; không để lộ credentials. | Planned |
| `T9_07_Success_Failure_Queues.png` | Relationship, Connection, queue thành công và nhánh xử lý lỗi thực tế. | Minh chứng Error Handling; không chụp sơ đồ đề xuất thay cho cấu hình. | Planned |
| `T9_08_Scheduling_Queue_Settings.png` | Scheduling, Concurrent Tasks, giới hạn batch và Back Pressure thực tế. | Minh chứng quản lý tải và queue. | Planned |
| `T9_09_Reporting_Data_Verification.png` | Truy vấn/kiểm tra dữ liệu đích, số lượng và duplicate đã che dữ liệu nhạy cảm. | Minh chứng kết quả sau ghi. | Planned |

## 11. Trạng thái hoàn thành

| Work Item | Mô tả | Status | Evidence / Notes |
|---|---|---|---|
| Môi trường NiFi | Xác định phiên bản và cấu hình container. | Completed | `infra/nifi/docker-compose.yml` pin phiên bản NiFi `2.4.0`; không đồng nghĩa container đang chạy. |
| Process Group | Xác nhận Process Group `ScentStation-ETL-Sync` hiện hữu trên runtime. | Not Verified | Tên có trong tài liệu Task 4–5; không có flow export hoặc ảnh runtime trong repository. |
| Controller Services | Kiểm tra hai DBCP pool và tái sử dụng, không tạo trùng. | Partially Completed | Task 5 báo cáo hai pool ở trạng thái `Enabled`; tên hiện hành và trạng thái live chưa được kiểm chứng. |
| Record Reader/Writer | Kiểm tra service và tham chiếu từ Processor. | Partially Completed | Task 4–5 ghi tên, loại và trạng thái; thiếu flow export để xác nhận cấu hình hiện thời. |
| Processor Extract/Transform/Load | Xác nhận ba Processor cùng cấu hình. | Partially Completed | Task 5 ghi nhận ba Processor và cấu hình cơ bản; runtime hiện tại chưa xác minh. |
| Lấy dữ liệu `orders` và `order_items` | JOIN dữ liệu Order/Order Items vào Payment đúng quy tắc. | Proposed | Schema hỗ trợ quan hệ; chưa xác nhận Processor/JOIN hoặc quy tắc chọn `product_id`. |
| Mapping vào `transactions` | Ánh xạ và kiểm tra mọi cột cần thiết. | Partially Completed | Mapping Payment cơ bản được Task 5 ghi nhận; enrichment và chuyển đổi kiểu/precision chưa hoàn chỉnh hoặc chưa được chứng minh. |
| Relationship success | Xác nhận các Connection `success`. | Partially Completed | Hai Connection được Task 5 ghi nhận; chưa xác minh trên runtime hiện tại. |
| Failure / lưu dữ liệu lỗi | Thiết lập và kiểm tra nhánh lỗi. | Pending | Task 5 ghi không có nhánh `failure` riêng; chưa có bằng chứng error sink. |
| Retry và recovery | Cấu hình retry có giới hạn, replay và phục hồi. | Pending | Chưa có bằng chứng cấu hình hoặc kiểm thử retry NiFi. |
| Scheduling / giới hạn / Back Pressure | Xác định và kiểm tra các giới hạn vận hành. | Pending | Run Schedule, Concurrent Tasks, batch size và Back Pressure chưa được xác minh. |
| Kiểm thử hiện hành | Chạy lại success, failure, đối soát và duplicate check. | Not Verified | Task 5 có kết quả kiểm thử lịch sử trong tài liệu; Task 9 không chạy lại kiểm thử. |
| Ảnh minh chứng | Thu thập ảnh cấu hình và kiểm thử thực tế. | Pending | Chưa tìm thấy ảnh trong `docs/nifi/`; danh sách đề xuất ở mục 10. |
| Sẵn sàng Production | Chấp thuận kiến trúc, cấu hình, xử lý lỗi, tải và vận hành. | Pending | Không có căn cứ để tuyên bố Production Ready hoặc đã triển khai Production. |

## 12. Giới hạn và khuyến nghị

### Giới hạn và vấn đề chưa xác minh

- Repository không có flow definition/export của NiFi; cấu hình Processor và Controller Service phải được đối chiếu trên NiFi runtime.
- Tên trong yêu cầu `OrderDBCPConnectionPool`/`ReportingDBCPConnectionPool` không trùng cách ghi tên trong Task 3–5 (`OrderDB-Connection-Pool`/`ReportingDB-Connection-Pool`). Chưa xác nhận chúng có phải cùng service.
- Tài liệu Task 5 chỉ mô tả đọc `payments`; chưa chứng minh flow có JOIN `orders` hoặc `order_items`.
- Chưa có quy tắc map `product_id` khi một order có nhiều item. JOIN trực tiếp có thể tạo nhiều dòng cho một `reference`.
- Khác biệt kiểu/độ chính xác gồm `order_id` số sang chuỗi, `amount` `DECIMAL(19,4)` sang `DECIMAL(15,2)`, `currency` `CHAR(3)` sang `VARCHAR(10)`, và thời gian `DATETIME(6)` sang `DATETIME`.
- `payments` không có `updated_at`; cách phát hiện cập nhật Payment, watermark và giới hạn dữ liệu chưa được xác nhận. Tài liệu Task 5 báo cáo full scan theo mỗi lần chạy do `Maximum-value Columns` để trống.
- Chưa có bằng chứng về nhánh failure, kho lỗi, retry, backoff, lịch chạy, batch size, Concurrent Tasks hoặc Back Pressure.
- Các kết quả Task 5 là báo cáo kiểm thử trước đây; không thay thế kiểm tra lại cấu hình hoặc dữ liệu hiện tại.

### Rủi ro và khuyến nghị trước khi chạy thật

1. **Xác nhận ranh giới kiến trúc:** Task 1 ghi nhận Order đã gửi Payment sang Reporting và có cơ chế đồng bộ hiện hữu; Task 7–8 cũng phân tích luồng Kafka/Outbox và phương án NiFi. Trước khi bật ghi NiFi vào `transactions`, cần quyết định rõ NiFi thay thế hay phối hợp thế nào với luồng hiện hữu. Tránh hai nguồn cùng ghi và cập nhật cùng giao dịch nếu chưa có kế hoạch cutover, đối soát và rollback được duyệt.
2. **Chốt dữ liệu đích:** thống nhất quy tắc một dòng `transactions` cho mỗi payment, lựa chọn/diễn giải `product_id`, cùng chính sách amount, status và thời gian.
3. **Chốt quyền truy cập:** xác định quyền tối thiểu cho nguồn và đích; bảo vệ credential bằng cơ chế secret của môi trường; không đưa secret vào flow export, Jira hoặc ảnh chụp.
4. **Thiết kế Error Handling:** phân loại lỗi tạm thời và lỗi dữ liệu; giới hạn retry, định nghĩa nơi lưu record lỗi, chính sách replay, thời hạn lưu và cảnh báo. Kiểm tra Relationship riêng theo từng Processor.
5. **Giới hạn tải:** chốt lịch, batch và Back Pressure sau khi thử nghiệm trên dữ liệu đại diện; không dùng full scan thường xuyên nếu quy mô dữ liệu gây tải không phù hợp.
6. **Đối soát trước triển khai:** kiểm thử dữ liệu mới, cập nhật trạng thái, chạy lại batch, duplicate, lỗi kết nối và lỗi ghi; xác nhận kết quả ở database đích độc lập với thống kê queue.
7. **Quản lý thay đổi:** lưu flow export đã được kiểm duyệt theo quy trình dự án và chuẩn bị phương án phục hồi; repository hiện chưa có flow được quản lý phiên bản.

## 13. Kết luận

Repository xác nhận môi trường NiFi `2.4.0`, JDBC driver cho MySQL, schema nguồn `order_db` và schema đích `scentstation_reporting`. Tài liệu Task 5 ghi nhận một flow ETL thử nghiệm gồm bước đọc `payments`, chuẩn hóa `status` và ghi `transactions` bằng `UPSERT` theo `reference`, cùng hai Connection `success` và kết quả kiểm thử giới hạn.

Chưa có bằng chứng được quản lý phiên bản để xác nhận cấu hình runtime hiện tại, JOIN `orders`/`order_items`, mapping đầy đủ, nhánh `failure`, Retry, lưu dữ liệu lỗi, Scheduling hoặc Back Pressure. Do đó, Task 9 hiện ở mức **một phần đã được ghi nhận và còn nhiều hạng mục cần xác minh/hoàn thiện**; chưa đủ căn cứ tuyên bố ETL đã sẵn sàng Production hoặc đã triển khai Production.
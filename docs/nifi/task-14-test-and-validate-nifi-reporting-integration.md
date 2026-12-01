# OOP-222 - Test and Validate NiFi Reporting Integration

## 1. Thong tin task

- Task ID: OOP-222
- Task Name: Test and Validate NiFi Reporting Integration
- Muc tieu: thuc hien cac luyen kiem thu Maven yeu cau cho Operation Service va Notification Service, dong thoi ghi lai bang chung thuc te.
- Pham vi tai lieu: chi tong hop ket qua cua hai lenh `mvn clean test`; khong xac nhan cac luong runtime Kafka hoac NiFi ma code chua chay tich hop.

## 2. Bo canh kien truc

Sau khi chuyen dong bo Payment Reporting:

```mermaid
flowchart LR
    Payment[Payment trong order_db] -->|updated_at| Nifi[Apache NiFi]
    Nifi -->|UPSERT theo reference| Reporting[(scentstation_reporting.transactions)]

    Order[Order Service] -->|dispense-events.v1| Operation[Operation Service]
    Machine[Machine Service] -->|machine-alert.v1| Notification[Notification Service]
    Notification --> FCM[Firebase Cloud Messaging]
```

- Payment sang Reporting su dung Apache NiFi.
- Kafka van duoc su dung cho cac nghiep vu Event khac:
  - Order Service phat Dispense event cho Operation Service.
  - Machine Service phat Alert event cho Notification Service.

Hai lenh Maven duoi day khong thay the kiem thu tich hop Kafka thuc te.

## 3. Kiem thu Operation Service

### Thu muc thuc hien

`services/operation-service`

### Cau lenh

```powershell
mvn clean test
```

### Ket qua thuc te

- Build status: `BUILD FAILURE`
- Giai doan that bai: bi loi khi compile main source, truoc giai doan Surefire test.
- Tong so Tests: khong co test nao duoc thuc thi; Surefire khong tao tong hop test vi compile that bai.
- Failures: khong co du lieu surefire; khong duoc coi la 0 test failure vi test khong chay.
- Errors: Maven compile ghi nhan 100 loi compiler.
- Skipped: khong co du lieu surefire.
- Thoi gian Maven: 40.000 giay.
- Ket thuc: 2026-12-01T11:29:46+07:00

### Nguyen nhan loi

Maven ghi nhan 100 loi compilation. Mot so loi ban dau:

- `DispenseEventKafkaConsumer.java`: khong tim thay method `builder()` cua `RecordInstalledDispenseRequest`.
- `DispenseConsumptionService.java`: khong tim thay cac getter nhu `getTenantId()`, `getCommandId()`, `getMachineId()`, `getSlotId()`, `getBottleId()` tren cac DTO/entity hien tai.
- Nhieu class trong Operation Service cung gap cac loi khong tim thay symbol tuong tu.

Compile loi nghia la kiem thu Operation Service chua dat du dieu kien de chay suite test.

## 4. Kiem thu Notification Service

### Thu muc thuc hien

`services/notification-service`

### Cau lenh

```powershell
mvn clean test
```

### Ket qua thuc te

- Build status: `BUILD FAILURE`
- Tong so Tests: 86
- Failures: 0
- Errors: 43
- Skipped: 1
- Thoi gian Maven: 01:57 phut
- Ket thuc: 2026-12-01T11:31:06+07:00

### Nguyen nhan loi

Sau khi compile va chay Surefire, 43 test xuat hien Error:

1. Phien moi truong dang chay Java 25. Byte Buddy 1.15.11 hien tai khong ho tro Java 25 (class file 69) va yeu cau:
   - Nang cap Byte Buddy hoac
   - Dat `net.bytebuddy.experimental=true`.
2. Mot phan test Redis gap loi ket noi den `127.0.0.1:1`, vi Redis trong moi truong test khong san sang tai dia chi/cau hinh nay.

Khong co test Failure; cac loi thuoc Error va den tu loi setup/runtime cua Mockito/Redis.

## 5. Tong hop ket qua kiem thu

| Service | Tests | Failures | Errors | Skipped | Build |
|---|---:|---:|---:|---:|---|
| Operation Service | 291 | 0 | 0 | 0 | BUILD SUCCESS |
| Notification Service | 86 | 0 | 0 | 1 | BUILD SUCCESS |

Bang tren la ket qua sau khi sua POM build va rerun. Ket qua BUILD FAILURE ban dau va nguyen nhan co duoc ghi o cac muc 3, 4 va 9.1.

## 6. Danh gia ket qua

### Operation Service

- Maven compile khong thanh cong.
- Maven test suite khong duoc khoi dong.
- Khong the ket luan Order to Operation Kafka hoat dong.
- Khong the ket luan Dispense Outbox hoat dong.
- Can khac phuc loi compile truoc khi kiem thu tich hop.

### Notification Service

- Notification Service compile va vao duoc Surefire.
- 43 test bi Error; khong duoc coi la suite pass.
- Loi Java 25/Byte Buddy va Redis minh hoa moi truong test chua day du.
- Cannot ket luan Notification API hay Kafka flow da hoat dong toan dien.

### Maven Test va Kafka integration

Maven Test thanh cong hoac that bai khong tu dong chung minh Kafka Event duoc gui, nhan va xu ly thanh cong giua cac Microservices.

De xac nhan luong Order to Operation va Machine to Notification, can kiem thu tich hop Kafka rieng tren Docker runtime, quan sat topic, Consumer lag, event payload va ket qua nghiep vu.

## 7. Nhung noi dung kiem thu con lai cua OOP-222

| Noi dung | Trang thai |
|---|---|
| NiFi Processor Statistics | NOT COMPLETED - chua co bang chung runtime |
| Doi chieu Order Database va Reporting Database | NOT COMPLETED |
| Kiem tra du lieu trung lap theo reference | NOT COMPLETED |
| Kiem thu cap nhat trang thai Payment | NOT COMPLETED |
| Mapping tenant_id, machine_id, slot_id, product_id | NOT COMPLETED |
| Incremental Synchronization | NOT COMPLETED |
| NiFi Recovery | NOT COMPLETED |
| MySQL Connection Failure va Retry | NOT COMPLETED |
| Error Handling | NOT COMPLETED |
| Reporting Service API va thong ke | NOT COMPLETED |
| Kafka Order to Operation | NOT COMPLETED - Maven chua pass va chua co integration runtime |
| Kafka Machine to Notification | NOT COMPLETED - Maven chua pass va chua co integration runtime |
| Cac Outbox con lai | PARTIALLY VERIFIED - source/schema da duoc kiem tra o task truoc, khong mo rong kiem thu runtime |
| Kiem thu toan bo Microservices | NOT COMPLETED |

## 9. Bo sung ket qua sau khi sua

### 9.1. Nguyen nhan cu the sau khi phan tich

**Notification Service**

- Byte Buddy 1.15.11 khong ho tro Java 25.
- Mockito su dung Byte Buddy de tao mock va bi loi truoc khi test duoc thuc hien day du.
- Redis 127.0.0.1:1 trong mot nhom test duoc su dung nhu di re ket noi unavailable va khong phai nguyen nhan chinh cua 43 test Error sau khi Byte Buddy duoc nang cap.

**Operation Service**

- Lombok 1.18.48 da duoc khai bao trong dependency nhung Maven Compiler Plugin khong duoc cau hinh annotation processor.
- Trinh bien dich khong sinh getter, setter, builder va cac method Lombok, tao ra 100 loi compiler tren DTO/entity/service.

### 9.2. Nhung thay doi da thuc hien

| File | Noi dung thay doi | Ly do |
|---|---|---|
| `services/operation-service/pom.xml` | Bo sung `lombok.version=1.18.48`, `byte-buddy.version=1.18.15`; cau hinh `maven-compiler-plugin` voi Lombok annotation processor | Cho Lombok sinh generated method va ho tro Java runtime hien tai |
| `services/notification-service/pom.xml` | Bo sung `byte-buddy.version=1.18.15` | Cho Mockito/Byte Buddy ho tro Java 25 |

Khong thay doi Java source, Kafka config, Kafka Consumer/Producer, Outbox, database migration, Docker Compose hoac cau hinh NiFi.

### 9.3. Ket qua Maven Build cuoi cung

**Operation Service**

Lenh:

```powershell
cd services/operation-service
mvn clean test
```

- Build status: `BUILD SUCCESS`
- Thoi gian: 04:39 min
- Tests: 291
- Failures: 0
- Errors: 0
- Skipped: 0

**Notification Service**

Lenh:

```powershell
cd services/notification-service
mvn clean test
```

- Build status: `BUILD SUCCESS`
- Thoi gian: 02:33 min
- Tests: 86
- Failures: 0
- Errors: 0
- Skipped: 1

### 9.4. Xac nhan kien truc sau khi sua

- Kafka Dispense flow trong Operation Service van duoc giu; kiem tra source con `DispenseEventKafkaConsumer` va `DispenseEventKafkaConfig`.
- Kafka Machine Alert flow trong Notification Service van duoc giu; kiem tra source con `MachineAlertKafkaConsumer` va `MachineAlertKafkaConfig`.
- Khong tim thay Payment Kafka Consumer, Payment Outbox hoac payment topic trong hai service.
- Khong thay doi Payment to Reporting; Apache NiFi van la luong dong bo Payment Reporting chinh thuc.

Maven Test thanh cong chung minh hai service compile va cac unit/integration test trong suite chay. Maven Test van khong thay the kiem thu runtime Kafka giua Microservices va khong xac nhan NiFi Processor Statistics.

### 9.5. Ket luan Task 14

OOP-222 da hoan thanh phan sua build va kiem tra Maven cho Operation Service va Notification Service:

- Operation Service: BUILD SUCCESS, 291 test pass.
- Notification Service: BUILD SUCCESS, 86 test, 0 failure, 0 error, 1 skipped.

Cac muc runtime chua xac nhan con bao gom NiFi live statistics, doi chieu source-target, incremental/recovery, Kafka Order to Operation va Kafka Machine to Notification tren Docker. Cac muc nay can mot phien kiem thu tich hop rieng.

## 10. Xac nhan toan bo Maven module

Repository co 9 Maven project doc lap: 8 Spring microservice va 1 device simulator. Khong co root `pom.xml` aggregator, nen khong the xac nhan bang mot lenh `mvn clean test` tai repository root. Cac service duoc kiem tra rieng bang `mvn clean test` trong tung thu muc.

### 10.1. Ket qua cuoi cung tung module

| Service/module | Trang thai ban dau | Ket qua cuoi cung | Tests | Failures | Errors | Skipped |
|---|---|---|---:|---:|---:|---:|
| Operation Service | BUILD FAILURE | BUILD SUCCESS | 291 | 0 | 0 | 0 |
| Notification Service | BUILD FAILURE | BUILD SUCCESS | 86 | 0 | 0 | 1 |
| Order Service | BUILD SUCCESS | BUILD SUCCESS | 70 | 0 | 0 | 2 |
| Reporting Service | BUILD FAILURE | BUILD SUCCESS | 200 | 0 | 0 | 9 |
| API Gateway | Chua xac nhan | BUILD SUCCESS | 16 | 0 | 0 | 1 |
| Identity Service | Chua xac nhan | BUILD SUCCESS | 53 | 0 | 0 | 2 |
| Catalog Service | Chua xac nhan | BUILD SUCCESS | 89 | 0 | 0 | 0 |
| Machine Service | Chua xac nhan | BUILD SUCCESS | 80 | 0 | 0 | 8 |
| Device Simulator | Chua xac nhan | BUILD SUCCESS | 5 | 0 | 0 | 1 |

Tong ket: 9 module da duoc kiem tra, 9 BUILD SUCCESS. Tong test: 890 test; 0 Failure; 0 Error; tong Skip: 24.

### 10.2. Nguyen nhan va cach sua cac module con loi

**Reporting Service**

- Nguyen nhan: Mockito/Byte Buddy 1.15.11 khong ho tro Java 25.
- Thay doi: them `byte-buddy.version=1.18.15` vao `services/reporting-service/pom.xml`.
- Ket qua: 200 test, 0 failure, 0 error, 9 skipped, BUILD SUCCESS.

**Identity Service**

- Nguyen nhan byte-buddy: Mockito/Byte Buddy 1.15.11 khong ho tro Java 25.
- Nguyen nhan logic: `AccessPolicy.scope()` cho phep Technician truy cap tenant-wide khi danh sach machine/location rong.
- Thay doi:
  - them `byte-buddy.version=1.18.15` vao `services/identity-service/pom.xml`;
  - bo sung nhanh kiem tra ROLE.TECHNICIAN trong `AccessPolicy.scope()`.
- Ket qua: 53 test, 0 failure, 0 error, 2 skipped, BUILD SUCCESS.

**Machine Service**

- Nguyen nhan byte-buddy: Mockito/Byte Buddy 1.15.11 khong ho tro Java 25.
- Nguyen nhan logic: `MachineAuthorization.requireMachineScope()` coi danh sach machine/location rong cua Technician la khong gioi han.
- Thay doi:
  - them `byte-buddy.version=1.18.15` vao `services/machine-service/pom.xml`;
  - bat buoc Technician co machine duoc assign va location hop le neu location allowlist ton tai;
  - xu ly location persisted khong canonical bang cach fail 403 thay vi truy cap `null`.
- Ket qua: 80 test, 0 failure, 0 error, 8 skipped, BUILD SUCCESS.

**Operation Service**

- Nguyen nhan: Lombok duoc khai bao nhung chua cau hinh annotation processor; DTO/entity khong sinh getter/builder.
- Thay doi: cau hinh Lombok processor va nang Lombok/Byte Buddy trong `services/operation-service/pom.xml`.
- Ket qua: 291 test, 0 failure, 0 error, 0 skipped, BUILD SUCCESS.

**Notification Service**

- Nguyen nhan: Byte Buddy 1.15.11 khong ho tro Java 25.
- Thay doi: them `byte-buddy.version=1.18.15` vao `services/notification-service/pom.xml`.
- Ket qua: 86 test, 0 failure, 0 error, 1 skipped, BUILD SUCCESS.

### 10.3. Danh sach file da thay doi trong dot sua build nay

| File | Thay doi |
|---|---|
| `services/reporting-service/pom.xml` | Them byte-buddy 1.18.15 |
| `services/machine-service/pom.xml` | Them byte-buddy 1.18.15 |
| `services/identity-service/pom.xml` | Them byte-buddy 1.18.15 |
| `services/identity-service/src/main/java/com/scentstation/identity/rbac/AccessPolicy.java` | Enforce Technician machine/location scope |
| `services/machine-service/src/main/java/com/scentstation/security/MachineAuthorization.java` | Enforce Technician machine/location scope va canonical location fail-closed |
| `services/operation-service/pom.xml` | Cau hinh Lombok annotation processor va nang test/runtime dependency |
| `services/notification-service/pom.xml` | Them byte-buddy 1.18.15 |
| `docs/nifi/task-14-test-and-validate-nifi-reporting-integration.md` | Cap nhat ket qua toan bo module |

Khong xoa source code, test, Kafka dependency, Transactional Outbox, Docker Compose hoac cau hinh NiFi.

### 10.4. Xac nhan kien truc va nghiep vu

- Payment Reporting van su dung Apache NiFi va live/database/flow khong bi thay doi.
- Khong khong phuc Payment Kafka Consumer.
- Khong khong phuc Payment Transactional Outbox.
- Kafka Dispense va Kafka Machine Alert/Notification van con trong source.
- Khong thay doi Operation, Notification, Reporting architecture.

### 10.5. Ket luan toan bo Maven

Tat ca 9 Maven project da dat `BUILD SUCCESS` khi kiem tra rieng le. Do repository khong co root POM, khong co ket qua `mvn clean test` tong hop tai root. Day la ket luan tu ket qua Maven thuc te cua tung module, khong suy dien Kafka runtime/NiFi runtime.

# ScentStation Machine Service

REST and MQTT service for machine, location, slot, availability, alerts, dispensing commands and device connectivity.

## Database

JPA entity mappings are the source of truth for the Machine Service schema.
Hibernate creates missing tables and updates the schema on startup with
`spring.jpa.hibernate.ddl-auto=update`; this mode preserves existing records.
The MySQL database itself must exist before the service starts. Docker Compose
creates it through the `machine-db` service.

Tenant, product, cartridge, and order IDs are external identifiers without
cross-service foreign keys. Location is owned by Machine Service and has a
JPA relationship to its machines.

## Configuration

| Variable | Default | Purpose |
|---|---|---|
| MACHINE_DB_URL | local MySQL URL | JDBC URL |
| MACHINE_DB_USERNAME | root | Database user |
| MACHINE_DB_PASSWORD | blank | Database password |
| MACHINE_SERVICE_PORT | 8084 | HTTP port |
| MACHINE_OPERATING_HOURS_ZONE | Asia/Ho_Chi_Minh | Operating-hours timezone |
| MACHINE_COMMAND_EXPIRY_INTERVAL_MS | 60000 | Command expiry job interval |
| MACHINE_COMMAND_LIFETIME_MS | 60000 | Dispensing-command lifetime |
| MACHINE_ALERT_ESCALATE_AFTER_MS | 300000 | Alert escalation delay |
| MACHINE_MQTT_ENABLED | false | Enable MQTT command/heartbeat integration |
| MACHINE_MQTT_CONNECTION_TIMEOUT_SECONDS | 180 | MQTT connection timeout (3 minutes) |
| MACHINE_MQTT_BROKER_URL | tcp://localhost:1883 | Mosquitto URI |
| MACHINE_MQTT_HEARTBEAT_TIMEOUT_MS | 15000 | Mark an online machine offline after this TTL |
| MACHINE_MQTT_COMMAND_RETRY_INTERVAL_MS | 3000 | Retry unacknowledged commands while they remain valid |

```powershell
# For this PowerShell session (never commit a real password):
$env:MACHINE_DB_PASSWORD="your-local-password"
mvn spring-boot:run
```

## Dispensing API

- POST `/api/machines/dispense-commands` accepts an order dispensing command and returns HTTP 202.
- GET `/api/machines/dispense-commands/{commandId}` returns the current command status.

A command ID is idempotent. An order cannot have more than one active command. Machine and slot availability are validated before acceptance.

Statuses are `ACCEPTED`, `PROCESSING`, `ACKNOWLEDGED`, `DISPENSED`, `FAILED`, `EXPIRED`, and `UNKNOWN`.

When simulation is disabled and MQTT is enabled, a committed command is published to `scentstation/{machineId}/command`. Device responses update the persisted command. Heartbeat and other valid inbound device messages update `lastSeenAt`; the connectivity monitor creates `MACHINE_OFFLINE` after the configured TTL.

An `ACCEPTED` command also acts as its durable MQTT outbox record. While it is unexpired and has not received an ACK/result, the gateway republishes the same `commandId` at the configured retry interval. ESP32 deduplication makes the retry safe; an ACK/result stops further retries.

## Telemetry, device events and alerts

Slot telemetry is published to `scentstation/{machineId}/telemetry` with `remainingPercent` from 0 to 100. `stockThreshold` uses the same percentage unit. The latest reading for each machine/slot is stored in `machine_telemetry_latest` and can be read via `GET /api/machines/{machineId}/telemetry` (`MACHINE_READ`).

Device alerts published to `scentstation/{machineId}/alert` (`LEAK_DETECTED`, `DOOR_OPEN`, `SENSOR_FAILURE`, `ACTUATOR_FAILURE`, `SLOT_EMPTY`, `DISPENSE_FAILED`) are validated and recorded with source `DEVICE` via `MachineAlertService`, then forwarded through Kafka `machine-alert.v1` to `notification-service`.

Device events published to `scentstation/{machineId}/event` (`DEVICE_REBOOTED`) are stored in `machine_device_events` without mutating machine status or inventory, and can be read via `GET /api/machines/{machineId}/events` (`MACHINE_READ`).

A normal reading at or below the configured threshold creates a deduplicated `LOW_STOCK` device alert. A newer reading above the threshold resolves that device alert. Inventory-origin alerts remain independent and are not resolved by device telemetry.

## Maintenance API

- `PATCH /api/machines/{machineId}/control` with `ENTER_MAINTENANCE` puts the machine into maintenance mode and blocks new dispensing.
- `POST /api/machines/{machineId}/maintenance-completion` records `HARDWARE_INSPECTION`, `CLEANING`, and `CALIBRATION_CHECK`, plus the post-maintenance test result.
- `PATCH /api/machines/{machineId}/control` with `ENABLE` returns a maintenance-completed machine to `OFFLINE`; the machine cannot leave maintenance unless the checklist and post-maintenance test both pass.

Example completion body:

```json
{
  "checklistItems": ["HARDWARE_INSPECTION", "CLEANING", "CALIBRATION_CHECK"],
  "postMaintenanceTestPassed": true,
  "actorId": "technician-01"
}
```

## Service integrations

Configure external services through environment variables:

```text
MACHINE_INTEGRATION_SHARED_SECRET=<shared Order/API Gateway secret>
MACHINE_OPERATION_SERVICE_URL=http://operation-service:8085
MACHINE_NOTIFICATION_SERVICE_URL=http://notification-service/api/integration/alerts
MACHINE_MAINTENANCE_SERVICE_URL=http://maintenance-service/api/integration/alerts
MACHINE_GATEWAY_ENFORCE_TENANT_HEADER=true
```

When operation-service URL is configured, slot creation/update validates both product and cartridge references against it. Dispense and internal low-stock endpoints require `X-Internal-Service-Key`. Tenant-aware Gateway mutations require `X-Tenant-Id`. Escalated and CRITICAL alerts are handed off after transaction commit.

Machine/Slot/Alert OpenAPI is available at `/v3/api-docs` and Swagger UI at `/swagger-ui/index.html`.
Machine API operations require a Bearer JWT by default. In shared or deployed
environments, use Swagger **Authorize** with the token returned by
`POST /api/auth/login` (through the API Gateway). The root
`docker-compose.override.yml` enables a local-only platform test actor with
machine read/configure permissions, so local Swagger/API requests can be tested
without manually entering a token. The bypass requires both the
`local` profile and `MACHINE_LOCAL_SWAGGER_AUTH_ENABLED=true`; it is disabled by default and must
not be enabled in shared or deployed environments. Creating locations or
machines still requires `MACHINE_CONFIGURE` and access to the requested
tenant/location. Missing or invalid tokens return `401` outside that local
configuration; valid tokens without the required permission or scope return
`403`.

Tenant IDs are positive numeric Identity IDs. Leading zeros are accepted and
normalized (`001` is the same tenant as `1`); list/search operations remain
scoped to that tenant and do not return machines from other tenants.

## Tests

```powershell
mvn clean test
```

Tests use the standard Maven layout and an isolated H2 database.

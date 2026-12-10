# Apache NiFi - Payment Reporting

The versioned configuration for Payment → Reporting is
[`provision-payment-reporting.ps1`](./provision-payment-reporting.ps1). It
provisions the `ScentStation-ETL-Sync` Process Group (or reuses the historical
`ScentStation-Payment-Reporting` group if that is the only one present):

```text
order_db.payments + orders + order_items
    -> QueryDatabaseTableRecord (SQL projection, incremental watermark)
    -> PutDatabaseRecord (UPSERT by reference)
    -> scentstation_reporting.transactions
```

The ETL projection queries source tables directly; it does not use
`reporting_payment_projection`, Kafka, or `payment_event_outbox`. The
`QueryDatabaseTableRecord` custom SQL performs the join, type mapping and
one-row-per-payment product selection (`MIN(product_id)`). The `PutFile`
processor `Save-ETL-Errors` stores failed load FlowFiles for investigation and
manual replay.

## Extracted records

The query emits these reporting fields, plus the internal watermark field:

`reference`, `order_id`, `tenant_id`, `machine_id`, `slot_id`, `product_id`,
`amount`, `currency`, `status`, `created_at`, `paid_at`, `updated_at`,
`updated_at_watermark`.

The Reporting `transactions` table has no `updated_at` column. The
`PutDatabaseRecord` configuration ignores unmatched fields, so `updated_at`
is carried through extraction for watermarking but is not written to the
destination. The internal `updated_at_watermark` is also ignored by the
destination writer.

`updated_at_watermark` is a lexically sortable value built from
`payments.updated_at` at microsecond precision and `payments.reference` as a
tie-breaker. This keeps payments that share an `updated_at` timestamp from
being skipped by a timestamp-only maximum-value state. NiFi retains the
maximum value in cluster state; first load is configured to start at the
beginning. A source query that fails does not complete its result scan or
advance that result's maximum. Load failures are saved to the ETL error
directory; they require operational review/replay and are not automatically
replayed by this flow.

## Processors and schedule

| Processor | Role | Scheduling |
|---|---|---|
| `Extract-Incremental-Payment-Data` | Poll source query and maintain the watermark | `TIMER_DRIVEN`, `3 mins`, 1 concurrent task |
| `Load-Transaction-Data` | UPSERT records into `transactions` by `reference` | `TIMER_DRIVEN`, `0 sec` (eligible whenever input is queued) |
| `Save-ETL-Errors` | Persist failed load FlowFiles | `TIMER_DRIVEN`, `0 sec` (eligible whenever input is queued) |

The SQL projection/aggregation is the Transform step inside the extract query;
this versioned provisioning script does not add a separate `UpdateRecord`
processor. Load and error processing are not delayed by a polling schedule.
The query processor's Order DB connection errors are logged/yielded by NiFi;
that processor has no `failure` relationship to route to `Save-ETL-Errors`.

## Controller Services

- `OrderDBConnectionPool` — MySQL DBCP source connection.
- `ReportingDBConnectionPool` — MySQL DBCP destination connection.
- `MySQLDialect` — standard database dialect service.
- `PaymentAvroWriter` — writes the query result records.
- `PaymentAvroReader` — reads records for `PutDatabaseRecord`.

Names differ from some historical task notes (`OrderDBCPConnectionPool`,
`ReportingDBCPConnectionPool`). The provisioner reuses the service names it
manages and does not create renamed duplicate pools.

## Start and provision

The local `start.ps1` wrapper requires Docker and also starts services; do not
use it where Docker operations are prohibited. With NiFi already running and
accessible, provision through its API:

```powershell
Copy-Item infra/nifi/.env.example infra/nifi/.env
# Set local NiFi credentials and database connection environment securely.
powershell.exe -NoProfile -ExecutionPolicy Bypass `
  -File infra/nifi/provision-payment-reporting.ps1 `
  -Schedule "3 mins"
```

The script reads credentials from `infra/nifi/.env`; do not commit that file.
It updates/stops and restarts the managed processors when applying
configuration. Review existing queues and running Process Groups before
provisioning a live NiFi instance.

## Verification

No NiFi runtime was reachable during the current configuration update; the
Processor state, Controller Service state, queues, SQL execution, destination
UPSERT, and error-file contents therefore remain unverified at runtime.
`infra/nifi/verify.ps1` checks only container/JDBC/network prerequisites and
does not validate the flow.

# Local runtime verification — 10/12/2026

## Evidence and scope

Reported by the developer from the Windows local integration checkout (main-based checkout with the Machine Redis test fix applied, as described in the test session). The exact local HEAD has not been captured in the supplied final logs. This is a record of those logs, not a claim that the entire personal branch or full system was deployed.

- Main reference: `b032e4b52e9df66ee8bec39df25b6e8b77afc48a`.
- Redis test fix on the personal branch: [db90cf3](https://github.com/phuoc523/reportDevelopingOOPsoftware/commit/db90cf39218b6cf44ebb43ea702ed9659dc38acc).
- [TV1 Advanced CI at db90cf3](https://github.com/phuoc523/reportDevelopingOOPsoftware/actions/runs/48497060103): completed successfully. This is separate from the local integration test.

## Local automated tests

| Module / scope | Tests | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| Identity | 77 | 0 | 0 | 0 |
| API Gateway | 20 | 0 | 0 | 0 |
| Machine Redis/cache | 4 | 0 | 0 | 0 |
| Catalog Redis/cache | 4 | 0 | 0 | 0 |
| Total | 105 | 0 | 0 | 0 |

All four selected runs reported BUILD SUCCESS. The Machine change corrects test comparison of deserialized DTO values and TTL tolerance, not production cache behavior.

## Real local Docker deployment

Four containers were healthy: Gateway, Identity, MySQL 8.4 and Redis 7.4. Gateway exposed on loopback port 8080. MySQL host port 3306 was unavailable; a local Compose override removed its host-port publication without changing internal DB connectivity. The local override and environment secrets are not included in this commit.

Memory snapshot: Gateway 209.9 MiB, Identity 321.5 MiB, MySQL 211.9 MiB, Redis 5.887 MiB (approximately 749.2 MiB total; excludes host and Docker overhead).

| Runtime check | Observed |
|---|---|
| GET /actuator/health | 200 |
| GET /api/auth/health | 200 |
| GET /api/auth/tenants | 200 |
| GET /api/auth/me without JWT | 401 |
| POST /internal/auth/introspect via Gateway | 404 |
| Redis PING | PONG |

All six checks matched expectations. TV1 Console opened and platform administrator login displayed 12 accounts and 3 brands at the time of the screenshot. A brand administrator was refused access to that console, as intended by the UI.

## Real login via Gateway

All eight local demo identities logged in successfully, returning the expected role: platform.admin (PLATFORM_SUPER_ADMIN), brand.admin/chanel.admin/dior.admin (BRAND_ADMIN), scent.ops (OPERATIONS_MANAGER), scent.tech (TECHNICIAN), scent.inventory (INVENTORY_STAFF), kiosk.customer (CUSTOMER). No passwords or tokens are recorded here.

## Outstanding checks / limitations

- Runtime JWT authentication, backend role denial, tenant isolation and logout/revocation acceptance checks still need final recorded results.
- Redis-focused results for Operation, Order, Reporting and Notification are not yet available in the supplied logs. Redis PING alone does not prove cache hit, invalidation, TTL, or rate-limit behavior.
- Full Machine MQTT suite was blocked by Mosquitto being unable to open its password file; the previous personal-branch strict regression also reported a Machine authorization test failure. These are not resolved by this Redis test fix.
- Admin Web npm install was interrupted (SIGINT), leaving Vite unavailable; UI integration across other roles is not verified.
- No complete eight-service deployment, hardware/ESP32, or payment end-to-end acceptance is claimed.

## Reproduce on the running local stack

Run `powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\Test-IdentityPlatform.ps1 -SmokeOnly` and `docker compose exec redis redis-cli ping`. For the remaining Redis tests follow [the Redis verification guide](../redis/verification.md). Keep the selected local Compose configuration and secrets out of Git.

Status: verified checks passed; full acceptance remains open.

# Identity & Platform Console — phase 1 (development)

Base: `b9b5a17`. New branch only. The UI is packaged inside the existing API Gateway JAR; no new container, dependency, port, schema, JWT format or shared Compose configuration. Scope: Platform Super Admin only; API authorization remains enforced by Identity. Browser token is kept only in memory. Closing/reloading the page clears the local token; explicit logout still revokes **all** account JWTs, including existing Admin Web sessions, and requires confirmation.

## Included in phase 1

- Read-only overview: account and tenant counts, login audit counts for the last 24 hours.
- Existing paginated audit search with page-specific CSV export (max 100 records per request, formula protection, no before/after payloads).
- Read-only runtime settings for Identity TTL and JWT expiry; current login-attempt rule.
- Gateway health, Identity health endpoint and optional existing Gateway Prometheus request count/average latency, not P95 or a live Redis status.
- Static responsive console: `http://localhost:8080/tv1-console/index.html`.

## Not implemented yet

Individual sessions, refresh-token rotation, editable policy storage, dedicated Redis cache metrics, detailed Gateway route/429 metrics. No fabricated data or unsupported claim of full system readiness. No new migrations. Any later schema or session change needs a compatibility plan and tests.

## Run / verify

Clone this branch into a NEW folder. Prepare the existing environment using the group's documented setup (preserve existing secrets/data; never run down -v or seed over existing data). Use the existing Compose project and configuration deliberately; do not run a second stack against occupied ports. Build/start only Identity and Gateway on the intended test stack if already running:

```powershell
docker compose up -d --build --no-deps identity-service api-gateway
Start-Process "http://localhost:8080/tv1-console/index.html"
```

For a fresh isolated stack use the group's normal launcher instead. Do not use `--no-deps` unless required infrastructure is already running.

```powershell
mvn -f services/identity-service/pom.xml test
mvn -f services/api-gateway/pom.xml test
node --check services/api-gateway/src/main/resources/static/tv1-console/console.js
```

Verify no-token 401, limited-role 403, platform overview 200, filtered CSV only contains the requested page, original endpoints unchanged, health and both existing frontends still work. Verify static assets in actual Gateway container, and compare branch diff to base before review. The old 88 tests are baseline evidence only; phase 1 is **NOT YET RUN** in Docker/Maven. Do not merge or deploy to group environment without successful tests and group agreement.

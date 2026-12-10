# TV1 — UI/RBAC regression and handoff (2026-12-10)

## Verified revision and scope
- Code under test: [4600122](https://github.com/phuoc523/reportDevelopingOOPsoftware/commit/4600122972b39a2a539b7f4e3117d467d7df5819).
- Branch: `feature/phung-tv1-ui-rbac-fix-20261210`.
- Base main: `b032e4b52e9df66ee8bec39df25b6e8b77afc48a`.
- Developer-supplied git log confirmed local HEAD and remote branch at the tested revision before running clean Maven tests, Node tests and production build. Evidence is local runtime/test output, not remote CI.
- Scope: Identity, Gateway, Admin Web account/tenant management; one existing Machine Redis integration test correction.

## Final regression
| Suite | Passed / total | Failures | Errors / skipped |
|---|---:|---:|---:|
| Identity Maven clean test | 84/84 | 0 | 0 / 0 |
| API Gateway Maven clean test | 20/20 | 0 | 0 / 0 |
| Admin Web Node tests | 16/16 | 0 | 0 cancelled / 0 skipped |
| Total | 120/120 | 0 | 0 skipped |

Both Maven builds reported BUILD SUCCESS. AccountAdminServiceTest: 11/11; TenantProfileInvalidationTest: 5/5; RedisTenantProfileCacheIntegrationTest: 3/3; RedisGatewayRateLimitIntegrationTest: 1/1. Six account-save frontend tests passed: no-op, redundant grant cleanup, retained grant, new grant, partial creation, and failure after profile update. TypeScript and Vite production build succeeded (40 modules transformed). The previous 111-test run is superseded, not added to the total.

## Runtime and browser evidence
- Tested revision: Identity image rebuilt; Gateway image built using unchanged cached layers; Identity, Gateway, MySQL and Redis all healthy. Gateway published on loopback port 8080.
- Brand Admin list shows appropriate staff actions; self and customer read-only; lock state visible.
- Earlier tested revision: brand profile has one edit button, unchanged profile disables Save, repeated-click test showed one PATCH (200) and one corresponding new audit entry. Original description restored.
- Earlier tested revision: technician diagnostic delegation cleared after changing to inventory staff and back; grant stayed unchecked after save and reopening. Locking the disposable account invalidated the previously issued token (HTTP 401).
- Final tested revision: disposable account unlocked, technician login and authenticated /me succeeded. Initial revocation check before the role change was confirmed saved returned the original technician principal; this was not a completed role-change test.
- After UI save confirmed inventory staff role, the original technician token returned HTTP 401. A fresh login returned INVENTORY_STAFF only, no TECHNICIAN or DIAGNOSTIC_SPRAY, with tenant and operational scopes retained. No JWTs or passwords are included in this report.
- Earlier main-based runtime checks (8/8 demo logins, 50/50 RBAC/JWT read/denial checks, 6/6 smoke) are historical and not added to the final regression total.

## Remaining limitations / integration review
- Browser Network and Audit Log verification of unchanged account saves on the final revision was not captured; automated no-op and duplicate-write tests passed.
- Account edits use multiple API transactions, not atomic rollback; frontend reports confirmed steps and requires refresh after partial or uncertain failure.
- Runtime JWT revocation on role change verified; isolated grant-only revocation not separately tested on this revision.
- Disposable local test account should be locked after testing; final cleanup not yet confirmed.
- Concurrent HTTP write/load tests and full browser coverage across roles not exhaustive. No remote GitHub Actions result confirmed.
- Final regression does not cover the entire stack: Redis Operation, Order, Reporting and Notification still need final evidence. Notification endpoints previously returned 500 while service was stopped. MQTT, payment and other team members' business flows not claimed verified. Earlier targeted Machine Redis test passed but was not rerun in the 120-test suite.

## Reproduce and integrate
From repository root, with Docker available for integration tests:
```powershell
mvn -B -ntp -f services/identity-service/pom.xml clean test
mvn -B -ntp -f services/api-gateway/pom.xml clean test
cd frontend/admin-web
npm test
npm run build
```

Review the branch diff against current main before merging. Integrate through a team review/PR or a clean integration branch; do not overwrite team changes. Keep local Compose overrides and environment secrets out of commits. Run CI and full-stack integration after merging.

Status: scoped TV1 code and local regression/runtime role revocation verified; ready for team review and integration, not a claim of full production readiness. Main remains unchanged.

# TV1 UI/RBAC regression verification — 2026-12-10

## Scope
This report records developer-supplied Windows PowerShell results and browser screenshots from the local integration checkout after applying the fixes at [0ff68ff](https://github.com/phuoc523/reportDevelopingOOPsoftware/commit/0ff68ff9d4d1b02e1eadf5633495955f65e3f607) and [eb005f4](https://github.com/phuoc523/reportDevelopingOOPsoftware/commit/eb005f4fe124062925b9a4ac01d9c8005448737f). The exact local HEAD was not captured in the final logs. These are reported local results, not independently executed remote CI results.

## Final regression
| Suite | Passed / total | Failures | Errors / skipped |
|---|---:|---:|---:|
| Identity Maven | 81/81 | 0 | 0 / 0 |
| API Gateway Maven | 20/20 | 0 | 0 / 0 |
| Admin Web Node tests | 10/10 | 0 | 0 cancelled / 0 skipped |
| Total | 111/111 | 0 | 0 skipped |

Both Maven builds reported BUILD SUCCESS. TenantProfileInvalidationTest reported 5 tests passed. RedisGatewayRateLimitIntegrationTest reported 1 test passed. TypeScript and Vite production build succeeded (38 modules transformed).

## Local runtime / UI evidence
- Four Docker containers (Identity, Gateway, MySQL, Redis) healthy after restart.
- Brand Admin account list shows read-only actions for self and customer, and management/lock actions for eligible staff. Locked-state column visible.
- Brand profile has a single edit button. Unchanged form disables Save.
- Repeated-click test with browser Network filtered by PATCH showed one successful tenant update (200, 102 ms); audit view showed one corresponding new event at 16:11:19 local time. Original description restored.
- Disposable technician account created with diagnostic grant; switched to inventory staff and back to technician. Grant remained unchecked after save and reopening the form.
- Disposable technician login and authenticated /me succeeded. After locking that account, the same previously issued JWT returned HTTP 401. No passwords or JWTs recorded.
- Eight UI/security acceptance items passed in the observed scenarios. Earlier main-based testing: 8/8 demo logins, 50/50 RBAC/JWT read/denial checks, 6/6 smoke checks. These earlier counts are not added to the 111 final regression tests.

## Remaining limitations
Runtime JWT revocation specifically after changing role or grants has not yet been independently exercised; token revocation after locking was observed. Concurrent HTTP writes and full browser monkey testing across all roles are not exhaustively verified. The backend uses a tenant row lock and tests identical sequential retries; no concurrent load result is claimed. Redis tests for Operation, Order, Reporting and Notification still need final evidence. Notification endpoints returned 500 while the service was not running; full-stack runtime is unverified. No MQTT, payment, or other member's business regression is claimed. The previously verified Redis Machine test fix is included but was not rerun in this final 111-test suite.

## Reproduction
Run from the repository root:
```powershell
mvn -B -ntp -f services/identity-service/pom.xml test
mvn -B -ntp -f services/api-gateway/pom.xml test
cd frontend/admin-web
npm test
npm run build
```

Status: scoped TV1 regression and observed UI acceptance passed; remaining checks above are open. Main is not modified by this report.

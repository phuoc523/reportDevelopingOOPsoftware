# TV1 final handoff

This checkout brings together the Identity and Gateway handoff from `b9b5a17` and `2dc838f` and the six-commit Platform Console and regression delivery ending at `dd4a6f9`. All three tips are ancestors of the integrated branch.

## Review map

| Area | Starting point |
|---|---|
| Identity, accounts, JWT and RBAC | [Identity Platform](../identity-platform.md) and [RBAC handoff](P1-RBAC-HANDOFF.md) |
| Tenant scope, cache and Gateway | [Identity and Gateway handoff](CLEANUP-HANDOFF.md), [Redis architecture](../redis/README.md) and [API conventions](../api-conventions.md) |
| Identity migration | [Pending approval migration](PENDING-APPROVAL-MIGRATION.md) |
| Account search and performance | [Performance verification](PERFORMANCE-VERIFICATION.md) |
| Platform Console and audit CSV | [Console](ADVANCED-CONSOLE-PHASE1.md) |
| Regression and scripts | [Strict regression](STRICT-REGRESSION.md) and [low-resource build](LOW-RESOURCE-BUILD.md) |
| IoT and monitoring context | [MQTT contract](../../contracts/mqtt/v1.md), [simulator design](../iot/device-simulator-design.md) and [monitoring](../monitoring.md) |

## Review commands

Run from an isolated checkout using Java 21 and Node.js.

```powershell
mvn -B -f services/identity-service/pom.xml test
mvn -B -f services/api-gateway/pom.xml test
node --test services/api-gateway/src/test/js/metrics.test.cjs
```

The Console introduces the existing admin-only routes from the six-commit delivery under `/api/platform/tv1-console`. The existing routes and data schema are carried forward. The strict workflow and startup scripts remain available with the original delivery configuration. Host checks and live runtime checks should be recorded separately.

## OOP review (Vietnamese)

[Quan hệ OOP và đối chiếu yêu cầu P1-01–P1-11](OOP-RELATIONSHIPS-TV1.md).

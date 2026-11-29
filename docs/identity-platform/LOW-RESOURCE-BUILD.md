# TV1 Advanced — low-resource build

## Boundaries

Only TV1 build configuration changes. Normal Compose still works the same way: Maven reads the new per-service `.mvn/jvm.config` in the existing shared Dockerfile build stage. No edit to shared Dockerfile, Compose, other services, frontend, database, JWT secret, volume, container or global Docker configuration.

| Resource | Guardrail |
|---|---|
| Maven JVM heap | 64 MiB initial, 384 MiB maximum |
| Maven JVM metaspace | 256 MiB maximum |
| Maven visible processors | 2 |
| Maven GC | Serial GC |
| Runtime container limits | Existing 512 MiB per TV1 service, unchanged |
| Runtime JVM heap | Existing default max 192 MiB, unchanged |
| Runtime log rotation | Existing local driver, 10m x 2 per container, unchanged |

Maven caps are JVM options, not a hard cap on total build RAM, native memory, test forks, Docker, or whole-machine use. Caller-provided JVM options may override defaults. Runtime must be measured before lowering any cap; do not trade reliability for small memory numbers.

## Optional Windows build command

From the Advanced clone, after pulling the latest committed version:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File ".\docs\identity-platform\BUILD-TV1-LITE.ps1"
```

The script builds Identity then Gateway using the original Dockerfile, with a small committed-source build context per service. It requires git, Docker Desktop, and Windows tar.exe. It does not require local Maven. Temporary source archives are removed on completion/failure. Images are tagged separately using the commit SHA; running containers are untouched. No push, deployment, pruning, seeding, volume removal, or secret transfer.

The conservative local-build guard checks free Windows RAM >= 2.5 GiB, system disk >= 8 GiB, work disk >= 2 GiB, and Docker memory >= 3.5 GiB. These are selected safety margins, not measured minimum requirements. Docker storage may live on a different disk; a passed guard is not a guarantee. With approximately 0.97 GiB free RAM and 5.47 GiB system disk, the observed host should not build locally. Build/test on a stronger machine or authorized CI, then load verified compatible images. Do not lower guard values simply to force a build.

## Verification status

Configuration and script added; no Maven/Docker build or performance benchmark executed in this session. The original Dockerfile skips Maven tests during packaging. Test both TV1 modules separately, validate the Console and original endpoints, and compare runtime memory/latency on the same workload before claiming optimization or deployment readiness. Low-resource full-system runtime depends on all modules, not only TV1.

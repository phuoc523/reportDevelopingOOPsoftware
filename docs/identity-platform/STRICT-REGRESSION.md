# Strict regression (test only)

Runs in a disposable GitHub-hosted runner, with freshly generated credentials and a unique Compose project. Tests never point to a developer's database, call payment/device endpoints, or publish a deployment. Existing business modules are tested as-is; failures are reported, not suppressed or repaired outside TV1. The TV1 offline workflow separately runs the complete Identity and Gateway Maven suites. Browser artifacts contain only synthetic CI accounts and data.

This supplements unit/integration tests with real MySQL, Redis, Gateway, JWT, account lifecycle, tenant isolation, audit CSV and browser checks. It does not certify full production operation, all cross-service authorization paths, physical devices, notification delivery or weak Windows fresh-machine startup. No business source, Compose definition or release branch is changed. Record actual workflow conclusions before claiming acceptance.

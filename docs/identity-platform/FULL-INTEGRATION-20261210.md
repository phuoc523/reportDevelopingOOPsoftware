# Full-stack integration candidate — 2026-12-10

Source heads: cleancode-12-9 bd059a2; TV1 2f17090; Machine/Swagger 98a5c85; Order/NiFi 178816a. Main is unchanged.

Preserved the latest team CUSTOMER assignment policy; updated frontend RBAC test expectations. Customer password reset remains forbidden. Merged independent edits to MachineController, MachineAuthorization, application.properties and Compose override. Machine local Swagger fallback admin is explicitly disabled in the default override to require real authentication. The two feature branches remove their old SQL schema files in favor of JPA; verify schema compatibility on a separate demo database before using existing data.

The prior 120-test result applies only to the original TV1 revision. This candidate has not been compiled or run. Validate Maven/Node tests, full Docker startup, Swagger with real JWT, maintenance, kiosk/QR (mock), Redis and MQTT hardware separately. Other older divergent branches were not blanket-merged; verify their outstanding features with owners before selecting changes. Do not merge main until integration review passes.

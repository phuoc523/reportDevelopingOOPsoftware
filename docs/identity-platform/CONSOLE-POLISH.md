# Console visual polish

- Match Admin Web's existing deep green, gold and cream palette without modifying Admin/Kiosk source.
- Same Platform Super Admin, no new login store or permission changes.
- Show 24-hour JWT lifetime in hours when divisible by one hour.
- Keep unsupported functions in explanatory notes, not primary metrics.
- Display cumulative Gateway mean and interval mean between manual refreshes, using paired Micrometer timer counts/sums. Counter reset or missing data is unavailable. Not P95, not an Identity-only measurement. No polling or additional dependencies.
- Audit CSV uses the last submitted filter, not unsubmitted input edits. Only exports the current page.
- Console is included in the branch and Gateway build; no merge or second source repository needed. Build/test both TV1 modules on CI before replacing running images.
- Fresh machines still need Docker, configured .env, Node/npm for existing frontends and group data/HTTPS/device setup. See README. No automatic seed or deployment to an existing stack.

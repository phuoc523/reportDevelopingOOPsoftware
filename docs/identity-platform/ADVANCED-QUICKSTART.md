# Advanced — initial startup on a new Windows machine

The branch includes all original group source plus the Console inside API Gateway. No merging, copying a second frontend, or source overlay is needed. Prepare Docker Desktop (Linux engine), Git, Node.js 24/npm and a local .env using the existing README and .env.example. Never overwrite existing .env, share real secrets, or reset a database.

From a fresh clone:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\RUN-SCENTSTATION-ADVANCED.ps1
```

Optional: pass `-OfflineImages "E:\TV1-Offline"` pointing to the extracted artifact from the matching successful CI commit. This avoids building TV1 locally; the other group services still build normally. The launcher starts the existing default Compose stack sequentially, with original resource limits; it launches Admin/Kiosk Vite dev servers bound to loopback. It does not add containers or modify any existing service definition. It will refuse existing ScentStation containers, prior volumes for its own project, occupied TCP ports, or insufficient conservative resources. It does not seed data, enable optional HTTPS/monitoring, configure hardware, or deploy to an existing stack. Those remain the original project procedures.

For restarts after initial setup use the original Compose commands with project name `scentstation-advanced`, and the existing frontend startup commands. For an existing live stack such as scentstation-local, do not use this new-machine launcher; use the separate verified-image update procedure with backup and rollback.

The launcher syntax is checked in CI. Full fresh Windows installation, startup, demo data and end-to-end business flows are not yet validated by this workflow. Resource guards are conservative margins, not measured full-system minimum requirements. A weak machine without enough resources to build the other services still needs prebuilt compatible images or a stronger build machine.

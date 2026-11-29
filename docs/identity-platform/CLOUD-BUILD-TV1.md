# TV1 Advanced — cloud build and offline images

The dedicated workflow runs only for the Advanced branch. It checks Console syntax, runs Maven tests for Identity and Gateway, and only if every step succeeds builds both images sequentially using the existing Dockerfile and a clean git archive per service. No production credentials, registry push, deployment, or database access. The original group CI remains unchanged.

Open Actions → TV1 Advanced - test and offline images → select the run for your exact local commit. Require a successful conclusion and check test reports (including any skipped tests). Download the matching `tv1-offline-images-<full SHA>` artifact to drive E and extract it there. Artifact retention is seven days; authorized repository access is required.

From the extracted folder, before any deployment:

```powershell
$expected = ((Get-Content .\SHA256SUMS | Where-Object { $_ -match ' tv1-images\.tar\.gz$' }) -split '\s+')[0]
if ((Get-FileHash .\tv1-images.tar.gz -Algorithm SHA256).Hash -ne $expected) { throw 'Checksum mismatch' }
Get-Content .\COMMIT.txt
docker load -i .\tv1-images.tar.gz
```

Compare COMMIT.txt with the successful run and your local source. Ensure Docker has adequate free storage before loading; the Windows disk containing Docker's virtual disk may differ from drive E. The tar is compressed and Docker load may require extra disk space. The checksum detects corruption, not publisher identity: download only from the trusted matching workflow.

Image tags: `scentstation-tv1-advanced:identity-service-<12-char SHA>` and `scentstation-tv1-advanced:api-gateway-<12-char SHA>`. Loading images does not replace running containers. Do not recreate services until the existing runtime configuration, mounts, secrets and rollback images have been verified locally. No merge or deployment is performed by CI. Cloud Maven success is not a full-system or low-RAM runtime acceptance test.

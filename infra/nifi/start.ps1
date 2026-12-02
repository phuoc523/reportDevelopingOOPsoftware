[CmdletBinding()]
param(
    [switch]$NoBuild
)

$ErrorActionPreference = "Stop"
$nifiDirectory = Split-Path -Parent $MyInvocation.MyCommand.Path
$envFile = Join-Path $nifiDirectory ".env"
$composeFile = Join-Path $nifiDirectory "docker-compose.yml"

if (-not (Test-Path -LiteralPath $envFile)) {
    throw "Missing infra/nifi/.env. Copy .env.example to .env and set a local NiFi password."
}

docker network inspect scentstation-backend *> $null
if ($LASTEXITCODE -ne 0) {
    throw "Network scentstation-backend does not exist. Start the backend first."
}

$arguments = @(
    "compose", "--env-file", $envFile, "-f", $composeFile,
    "up", "-d", "--wait", "--wait-timeout", "180"
)
if (-not $NoBuild) {
    $arguments += "--build"
}
docker @arguments
if ($LASTEXITCODE -ne 0) {
    throw "Unable to start NiFi."
}

& (Join-Path $nifiDirectory "verify.ps1")
& (Join-Path $nifiDirectory "provision-payment-reporting.ps1")

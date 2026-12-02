[CmdletBinding()]
param()

$ErrorActionPreference = "Stop"
$nifiDirectory = Split-Path -Parent $MyInvocation.MyCommand.Path
$envFile = Join-Path $nifiDirectory ".env"
$composeFile = Join-Path $nifiDirectory "docker-compose.yml"

if (-not (Test-Path -LiteralPath $envFile)) {
    throw "Missing infra/nifi/.env."
}

$containerId = docker compose --env-file $envFile -f $composeFile ps -q nifi
if ($LASTEXITCODE -ne 0 -or [string]::IsNullOrWhiteSpace($containerId)) {
    throw "NiFi container is not running."
}

docker compose --env-file $envFile -f $composeFile exec -T nifi `
    test -r /opt/nifi/nifi-current/lib/mysql-connector-j.jar
if ($LASTEXITCODE -ne 0) {
    throw "MySQL Connector/J was not found in NiFi."
}

$networkNames = docker inspect $containerId --format '{{range $name, $_ := .NetworkSettings.Networks}}{{$name}} {{end}}'
if ($networkNames -notmatch 'scentstation-backend') {
    throw "NiFi is not connected to the scentstation-backend network."
}

Write-Host "NiFi is running with the JDBC driver and backend network."
Write-Host "Open https://localhost:8443 and sign in using infra/nifi/.env."

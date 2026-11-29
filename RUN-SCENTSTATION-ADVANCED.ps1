# Initial startup on a configured fresh Windows machine only.
[CmdletBinding()]
param(
    [string]$OfflineImages
)
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$project = 'scentstation-advanced'
function Invoke-Checked([string]$Exe,[string[]]$Arguments) {
    & $Exe @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Exe failed (exit $LASTEXITCODE)." }
}
foreach ($exe in @('git','docker','node.exe','npm.cmd')) {
    if (-not (Get-Command $exe -ErrorAction SilentlyContinue)) { throw "Missing prerequisite: $exe" }
}
$branch = git -C $root branch --show-current
if ($LASTEXITCODE -ne 0 -or $branch -ne 'feature/phung-identity-platform-advanced') { throw 'Use the Advanced branch.' }
$sha = git -C $root rev-parse HEAD
if ($LASTEXITCODE -ne 0 -or "$sha" -notmatch '^[0-9a-f]{40}$') { throw 'Cannot read commit.' }
$dirty = git -C $root status --porcelain --untracked-files=no
if ($LASTEXITCODE -ne 0 -or $dirty) { throw 'Review tracked changes before startup.' }
$envFile = Join-Path $root '.env'
if (-not (Test-Path -LiteralPath $envFile -PathType Leaf)) { throw 'Prepare .env from .env.example per README. No existing .env is overwritten.' }
$v = node.exe --version
if ($LASTEXITCODE -ne 0 -or "$v" -notmatch '^v(\d+)\.') { throw 'Cannot read Node version.' }
if ([int]$Matches[1] -lt 24) { throw 'Node 24 or newer required.' }
$mem = docker info --format '{{.MemTotal}}'
if ($LASTEXITCODE -ne 0 -or "$mem" -notmatch '^\d+$') { throw 'Start Docker Desktop in Linux container mode.' }
if ([long]$mem -lt 3.5GB) { throw 'Docker RAM below conservative 3.5 GiB startup guard.' }
$existing = @(docker ps -a --format '{{.Names}}')
if ($LASTEXITCODE -ne 0) { throw 'Container inspection failed.' }
if (@($existing | Where-Object { $_ -like 'scentstation-*' -or $_ -like 'scentstation_*' }).Count -gt 0) {
    throw 'Existing ScentStation stack detected. This initial-start launcher will not replace it.'
}
$volumes = @(docker volume ls --filter "label=com.docker.compose.project=$project" --format '{{.Name}}')
if ($LASTEXITCODE -ne 0 -or $volumes.Count -gt 0) { throw 'Existing project volumes detected or volume inspection failed. Review existing stack instead.' }
$ram = (Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory / 1MB
$systemDrive = $env:SystemDrive.TrimEnd(':')
$disk = (Get-PSDrive -Name $systemDrive).Free / 1GB
$workDrive = [IO.Path]::GetPathRoot($root).Substring(0,1)
$work = (Get-PSDrive -Name $workDrive).Free / 1GB
if ($ram -lt 2.5 -or $disk -lt 15 -or $work -lt 5) {
    throw ('Initial-build guard: RAM={0:N2} GiB, system disk={1:N2} GiB, work disk={2:N2} GiB. No automatic deletion.' -f $ram,$disk,$work)
}
$compose = @('-p',$project,'--project-directory',$root,'--env-file',$envFile,'-f',(Join-Path $root 'docker-compose.yml'),'-f',(Join-Path $root 'docker-compose.override.yml'),'--parallel','1')
$json = docker compose @compose config --format json
if ($LASTEXITCODE -ne 0) { throw 'Invalid Compose configuration.' }
$config = $json | ConvertFrom-Json
$ports = @(7514,7515)
if (-not @($config.services.'api-gateway'.ports | Where-Object { [string]$_.published -eq '8080' -and [int]$_.target -eq 8080 }).Count) { throw 'Set API_GATEWAY_PORT=8080 for the existing frontend proxies.' }
foreach ($p in $config.services.PSObject.Properties) {
    if ($p.Value.PSObject.Properties['profiles'] -and @($p.Value.profiles).Count) { continue }
    if ($p.Value.PSObject.Properties['ports']) {
        foreach ($port in $p.Value.ports) { if ([string]$port.published -match '^\d+$') { $ports += [int]$port.published } }
    }
}
foreach ($port in ($ports | Sort-Object -Unique)) {
    if (Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue) { throw "Port $port already in use." }
}
$apps = @('admin-web','kiosk-web')
foreach ($app in $apps) {
    Push-Location (Join-Path $root "frontend\$app")
    try { Invoke-Checked 'npm.cmd' @('ci','--no-audit','--no-fund') }
    finally { Pop-Location }
}
$build = @($config.services.PSObject.Properties | Where-Object {
    $_.Value.PSObject.Properties['build'] -and -not ($_.Value.PSObject.Properties['profiles'] -and @($_.Value.profiles).Count)
} | ForEach-Object { $_.Name })
if ($OfflineImages) {
    $bundle = (Resolve-Path -LiteralPath $OfflineImages).Path
    if ((Get-Content -LiteralPath (Join-Path $bundle 'COMMIT.txt') -Raw).Trim() -cne $sha) { throw 'Offline artifact commit must match HEAD.' }
    $archive = Join-Path $bundle 'tv1-images.tar.gz'
    $line = @(Get-Content -LiteralPath (Join-Path $bundle 'SHA256SUMS') | Where-Object { $_ -match '^[0-9a-fA-F]{64}\s+tv1-images\.tar\.gz$' })
    if ($line.Count -ne 1 -or (Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash -ne ($line[0] -split '\s+')[0]) { throw 'Offline artifact checksum mismatch.' }
    Invoke-Checked 'docker' @('load','-i',$archive)
    $short = $sha.Substring(0,12)
    foreach ($service in @('identity-service','api-gateway')) {
        $svc = $config.services.$service
        $target = if ($svc.PSObject.Properties['image'] -and $svc.image) { [string]$svc.image } else { "$project-$service" }
        Invoke-Checked 'docker' @('tag',"scentstation-tv1-advanced:$service-$short",$target)
    }
    $build = @($build | Where-Object { $_ -notin @('identity-service','api-gateway') })
}
foreach ($service in $build) { Invoke-Checked 'docker' ($compose + @('build',$service)) }
Invoke-Checked 'docker' ($compose + @('up','-d','--no-build','--wait','--wait-timeout','300'))
$env:VITE_GATEWAY_URL = 'http://127.0.0.1:8080'
$node = (Get-Command node.exe).Source
foreach ($app in $apps) {
    $port = if ($app -eq 'admin-web') { '7514' } else { '7515' }
    Start-Process -FilePath $node -WorkingDirectory (Join-Path $root "frontend\$app") -ArgumentList @('node_modules/vite/bin/vite.js','--host','127.0.0.1','--port',$port,'--strictPort') | Out-Null
}
$urls = @('http://127.0.0.1:8080/actuator/health','http://127.0.0.1:8080/tv1-console/index.html','http://127.0.0.1:7514/','http://127.0.0.1:7515/')
foreach ($url in $urls) {
    $ready = $false
    for ($i=0; $i -lt 20; $i++) {
        try {
            $r = Invoke-WebRequest -Uri $url -UseBasicParsing -TimeoutSec 5
            if ($r.StatusCode -eq 200) { $ready = $true; break }
        } catch { Start-Sleep -Seconds 2 }
    }
    if (-not $ready) { throw "Endpoint not ready: $url. Inspect running services; no data was automatically deleted." }
    Write-Host "HTTP 200: $url"
}
Write-Host 'Initial stack and local pages reachable. Seed/demo accounts, HTTPS and device setup remain the existing documented group steps. HTTP checks do not prove business flow acceptance.'
Start-Process 'http://127.0.0.1:8080/tv1-console/index.html'

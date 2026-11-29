# Build only committed TV1 source. No container deployment or data operations.
[CmdletBinding()]
param()
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..\..')).Path
foreach ($command in @('git','docker','tar.exe')) {
    if (-not (Get-Command $command -ErrorAction SilentlyContinue)) {
        throw "Missing command: $command"
    }
}
$branch = git -C $root branch --show-current
if ($LASTEXITCODE -ne 0 -or $branch -ne 'feature/phung-identity-platform-advanced') {
    throw 'Run this script from the committed TV1 Advanced branch.'
}
$sha = git -C $root rev-parse HEAD
if ($LASTEXITCODE -ne 0 -or $sha -notmatch '^[0-9a-f]{40}$') { throw 'Cannot resolve HEAD.' }
$dirty = git -C $root status --porcelain --untracked-files=no
if ($LASTEXITCODE -ne 0 -or $dirty) {
    throw 'Tracked files are modified. Commit or review them before building.'
}
$engine = docker info --format '{{.MemTotal}}'
if ($LASTEXITCODE -ne 0 -or "$engine" -notmatch '^\d+$') { throw 'Docker Desktop is not ready.' }
if ([long]$engine -lt 3.5GB) { throw 'Docker memory below 3.5 GiB; use cloud/stronger machine for build.' }
$diskRoot = [IO.Path]::GetPathRoot($root)
$driveName = $diskRoot.Substring(0,1)

function Assert-Resources {
    $ram = (Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory / 1MB
    $systemDrive = $env:SystemDrive.TrimEnd(':')
    $disk = (Get-PSDrive -Name $systemDrive).Free / 1GB
    $workDisk = (Get-PSDrive -Name $driveName).Free / 1GB
    if ($ram -lt 2.5 -or $disk -lt 8 -or $workDisk -lt 2) {
        throw ('Resource guard: free RAM={0:N2} GiB, system disk={1:N2} GiB, work disk={2:N2} GiB. Close unused apps or build elsewhere; no automatic deletion.' -f $ram,$disk,$workDisk)
    }
}

Assert-Resources
$short = $sha.Substring(0,12)
foreach ($service in @('identity-service','api-gateway')) {
    Assert-Resources
    $stage = Join-Path $root ('.tv1-build-' + [guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Path $stage | Out-Null
    try {
        $archive = Join-Path $stage 'source.tar'
        # Only the selected service plus the existing shared Dockerfile; no .env, frontend or database data.
        git -C $root archive --format=tar "--output=$archive" $sha "services/$service" 'infra/docker/backend.Dockerfile'
        if ($LASTEXITCODE -ne 0) { throw "git archive failed: $service" }
        tar.exe -xf $archive -C $stage
        if ($LASTEXITCODE -ne 0) { throw "Archive extraction failed: $service" }
        Remove-Item -LiteralPath $archive
        $tag = "scentstation-tv1-advanced:$service-$short"
        Write-Host "Building $service -> $tag (existing containers untouched)"
        docker build -f (Join-Path $stage 'infra/docker/backend.Dockerfile') --build-arg "SERVICE=$service" -t $tag $stage
        if ($LASTEXITCODE -ne 0) { throw "Build failed: $service" }
        Write-Host "BUILT (tests not run): $tag"
    } finally {
        # Only delete this script's randomly named temporary source directory.
        Remove-Item -LiteralPath $stage -Recurse -Force
    }
}
Write-Host 'Both images built. No deployment performed. Run tests and verify configuration before replacing containers.'

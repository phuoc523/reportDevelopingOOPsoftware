[CmdletBinding()]
param()

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
if (-not $env:TV1P_STATE -or -not $env:TV1P_REPO) { throw 'Use RUN-TV1.ps1, not this internal script.' }

$toolingRoot = $env:TV1P_STATE
$pidFile = Join-Path $toolingRoot 'test-logs\tv1-lite-pids.json'
$mysqladminExe = (Join-Path $env:TV1P_MYSQL_BIN 'mysqladmin.exe')
$mysqlExeExpected = (Join-Path $env:TV1P_MYSQL_BIN 'mysqld.exe')
$javaExeExpected = $env:TV1P_JAVA
$mysqlDataDirExpected = (Join-Path $env:TV1P_STATE 'mysql-lite\data')

if (-not (Test-Path -LiteralPath $pidFile)) {
    Write-Host "No TV1 Lite PID file found ($pidFile). Nothing to stop."
    exit 0
}

$tracked = Get-Content -LiteralPath $pidFile -Raw | ConvertFrom-Json

function Get-WmiProc([int]$procId) {
    if ($procId -le 0) { return $null }
    Get-CimInstance Win32_Process -Filter "ProcessId = $procId" -ErrorAction SilentlyContinue
}

function Test-OwnedProcess([string]$role, $entry, [int]$procId) {
    $wmi = Get-WmiProc $procId
    if (-not $wmi) { return $null }

    $expectedExe = if ($role -eq 'mysql') { $mysqlExeExpected } else { $javaExeExpected }
    if ($entry.PSObject.Properties['ExecutablePath'] -and $entry.ExecutablePath) {
        $expectedExe = [string]$entry.ExecutablePath
    }
    if (-not $wmi.ExecutablePath -or ($wmi.ExecutablePath.ToLowerInvariant() -ne $expectedExe.ToLowerInvariant())) {
        Write-Warning "[$role] PID $procId executable '$($wmi.ExecutablePath)' does not match '$expectedExe'. Skipping."
        return $null
    }

    if ($entry.PSObject.Properties['CreationDate'] -and $entry.CreationDate -and $wmi.CreationDate) {
        $actualCreated = $wmi.CreationDate.ToUniversalTime().ToString('o')
        if ($actualCreated -ne [string]$entry.CreationDate) {
            Write-Warning "[$role] PID $procId CreationDate mismatch (possible PID reuse). Skipping."
            return $null
        }
    }

    $cmd = [string]$wmi.CommandLine
    if ($role -eq 'mysql') {
        if ($cmd -notlike "*$mysqlDataDirExpected*") {
            Write-Warning "[$role] PID $procId datadir does not match '$mysqlDataDirExpected'. Skipping."
            return $null
        }
    } elseif ($role -eq 'identity') {
        if ($cmd -notlike '*identity-service-0.0.1-SNAPSHOT.jar*' -or $cmd -notlike '*tv1-lite*') {
            Write-Warning "[$role] PID $procId command line does not match TV1 Lite Identity. Skipping."
            return $null
        }
    } elseif ($role -eq 'gateway') {
        if ($cmd -notlike '*api-gateway-0.0.1-SNAPSHOT.jar*' -or $cmd -notlike '*tv1-lite*') {
            Write-Warning "[$role] PID $procId command line does not match TV1 Lite Gateway. Skipping."
            return $null
        }
    }

    return $wmi
}

function Stop-OwnedJava([string]$role, $entry) {
    if (-not $entry) { return $true }
    $procId = [int]$entry.Pid
    $wmi = Test-OwnedProcess $role $entry $procId
    if (-not $wmi) {
        if (-not (Get-Process -Id $procId -ErrorAction SilentlyContinue)) {
            Write-Host "[$role] PID $procId already exited."
            return $true
        }
        return $false
    }

    $process = Get-Process -Id $procId -ErrorAction SilentlyContinue
    if (-not $process) { return $true }
    $ticks = $process.StartTime.ToUniversalTime().Ticks
    # WMI creation times have microsecond precision.
    if ([math]::Abs($ticks - $wmi.CreationDate.ToUniversalTime().Ticks) -gt 9) {
        Write-Warning "[$role] PID $procId start time changed. Skipping."
        return $false
    }
    & powershell.exe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'Stop-TV1ConsoleProcess.ps1') -TargetPid $procId -StartedUtcTicks $ticks
    if ($LASTEXITCODE -ne 0) {
        Write-Warning "[$role] PID $procId remains tracked after the normal shutdown attempt."
        return $false
    }
    Write-Host "[$role] PID $procId stopped."
    return $true
}

function Stop-OwnedMySql($entry) {
    if (-not $entry) { return $true }
    $pidsToCheck = [System.Collections.Generic.HashSet[int]]::new()
    $primaryPid = [int]$entry.Pid
    $launcherPid = if ($entry.PSObject.Properties['LauncherPid'] -and $entry.LauncherPid) { [int]$entry.LauncherPid } else { $primaryPid }

    $verifiedPrimary = Test-OwnedProcess 'mysql' $entry $primaryPid
    if ($verifiedPrimary) { [void]$pidsToCheck.Add($primaryPid) }

    if ($launcherPid -ne $primaryPid) {
        $verifiedLauncher = Test-OwnedProcess 'mysql' $entry $launcherPid
        if ($verifiedLauncher) { [void]$pidsToCheck.Add($launcherPid) }
    }

    # Also check actual listener on the tracked port in case monitor spawned a child
    $conn = Get-NetTCPConnection -LocalPort ([int]$entry.Port) -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($conn) {
        $listenPid = [int]$conn.OwningProcess
        $listenWmi = Get-WmiProc $listenPid
        if ($listenWmi -and $listenWmi.ExecutablePath -and ($listenWmi.ExecutablePath.ToLowerInvariant() -eq $mysqlExeExpected.ToLowerInvariant()) `
            -and $listenWmi.CommandLine -like "*$mysqlDataDirExpected*" `
            -and ($listenPid -eq $primaryPid -or [int]$listenWmi.ParentProcessId -eq $primaryPid -or [int]$listenWmi.ParentProcessId -eq $launcherPid)) {
            [void]$pidsToCheck.Add($listenPid)
        }
    }

    if ($conn -and (-not $verifiedPrimary -or $conn.OwningProcess -ne $primaryPid)) { throw "Refusing shutdown: unexpected MySQL listener." }
    if ($pidsToCheck.Count -eq 0) {
        if (-not (Get-Process -Id $primaryPid -ErrorAction SilentlyContinue)) {
            Write-Host "[mysql] PID $primaryPid already exited."
            return $true
        }
        return $false
    }

    if (-not (Test-Path -LiteralPath $mysqladminExe)) {
        throw "mysqladmin.exe not found at $mysqladminExe; refusing to force-stop MySQL."
    }

    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $env:MYSQL_PWD = ([System.Net.NetworkCredential]::new('', (Import-Clixml -LiteralPath (Join-Path $env:TV1P_STATE 'credential.dpapi.xml')).MySqlPassword).Password)
    & $mysqladminExe --no-defaults --protocol=TCP --host=127.0.0.1 --port=$($entry.Port) -u root shutdown 2>$null | Out-Null
    $rc = $LASTEXITCODE
    $env:MYSQL_PWD = $null
    $ErrorActionPreference = $prev

    # Wait up to 15s for graceful shutdown (never force-stop MySQL)
    for ($i = 0; $i -lt 30; $i++) {
        $alive = @($pidsToCheck | Where-Object { Get-Process -Id $_ -ErrorAction SilentlyContinue })
        if ($alive.Count -eq 0) {
            Write-Host "[mysql] PID(s) $($pidsToCheck -join ',') stopped gracefully (exit=$rc)."
            return $true
        }
        Start-Sleep -Milliseconds 500
    }

    $stillAlive = @($pidsToCheck | Where-Object { Get-Process -Id $_ -ErrorAction SilentlyContinue })
    throw "[mysql] Graceful shutdown timed out for PID(s) $($stillAlive -join ','). Not force-stopping to protect InnoDB data."
}

$allStopped = $true
if ($tracked.PSObject.Properties['gateway'])  { if (-not (Stop-OwnedJava 'gateway'  $tracked.gateway))  { $allStopped = $false } }
if ($allStopped -and $tracked.PSObject.Properties['identity']) { if (-not (Stop-OwnedJava 'identity' $tracked.identity)) { $allStopped = $false } }
if ($allStopped -and $tracked.PSObject.Properties['mysql'])    { if (-not (Stop-OwnedMySql $tracked.mysql))             { $allStopped = $false } }

if ($allStopped) {
    Remove-Item -LiteralPath $pidFile -Force -ErrorAction SilentlyContinue
} else {
    Write-Warning "Some entries in $pidFile were not stopped; retaining PID file."
}

if (-not $allStopped) { throw 'Some tracked processes remain; no force stop performed.' }

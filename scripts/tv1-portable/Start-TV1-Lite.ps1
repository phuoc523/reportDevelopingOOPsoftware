[CmdletBinding()]
param(
    [ValidateSet('Mode1', 'Mode2')]
    [string]$Mode = 'Mode2',

    [ValidateSet('Serial', 'G1')]
    [string]$GcMode = 'Serial',

    [int]$MySqlPort = 13308,
    [int]$IdentityPort = 8081,
    [int]$GatewayPort = 8088,
    [int]$RedisPort = 16379,

    [ValidateRange(2.5, 1024.0)]
    [double]$MinFreeRamGiB = 2.5,
    [double]$MinFreeDiskDGiB = 2.0,

    [string]$JwtSecret = ([System.Net.NetworkCredential]::new('', (Import-Clixml -LiteralPath (Join-Path $env:TV1P_STATE 'credential.dpapi.xml')).JwtSecret).Password),
    [string]$InternalServiceKey = ([System.Net.NetworkCredential]::new('', (Import-Clixml -LiteralPath (Join-Path $env:TV1P_STATE 'credential.dpapi.xml')).InternalServiceKey).Password),
    [string]$DocsUsername = 'tv1-docs',
    [string]$DocsPassword = ([System.Net.NetworkCredential]::new('', (Import-Clixml -LiteralPath (Join-Path $env:TV1P_STATE 'credential.dpapi.xml')).DocsPassword).Password),
    [string]$DocsPasswordHash = ([System.Net.NetworkCredential]::new('', (Import-Clixml -LiteralPath (Join-Path $env:TV1P_STATE 'credential.dpapi.xml')).DocsPasswordHash).Password)
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
if (-not $env:TV1P_STATE -or -not $env:TV1P_REPO) { throw 'Use RUN-TV1.ps1, not this internal script.' }


$repoRoot = $env:TV1P_REPO
$javaExe = $env:TV1P_JAVA
$mysqldExe = (Join-Path $env:TV1P_MYSQL_BIN 'mysqld.exe')
$mysqlExe = (Join-Path $env:TV1P_MYSQL_BIN 'mysql.exe')
$mysqladminExe = (Join-Path $env:TV1P_MYSQL_BIN 'mysqladmin.exe')

$toolingRoot = $env:TV1P_STATE
$javaTemp = Join-Path $toolingRoot 'java-temp'
$logDir = Join-Path $toolingRoot 'test-logs\tv1-lite-runtime'
$mysqlDataDir = Join-Path $toolingRoot 'mysql-lite\data'
$pidFile = Join-Path $toolingRoot 'test-logs\tv1-lite-pids.json'
$envFile = Join-Path $toolingRoot 'test-logs\tv1-lite-env.json'

foreach ($dir in @($javaTemp, $logDir, (Split-Path $mysqlDataDir -Parent))) {
    if (-not (Test-Path -LiteralPath $dir)) {
        New-Item -ItemType Directory -Force -Path $dir | Out-Null
    }
}

foreach ($bin in @($javaExe, $mysqldExe, $mysqlExe, $mysqladminExe)) {
    if (-not (Test-Path -LiteralPath $bin)) {
        throw "Required binary not found: $bin"
    }
}

$identityJar = Join-Path $repoRoot 'services\identity-service\target\identity-service-0.0.1-SNAPSHOT.jar'
$gatewayJar = Join-Path $repoRoot 'services\api-gateway\target\api-gateway-0.0.1-SNAPSHOT.jar'
if (-not (Test-Path -LiteralPath $identityJar)) { throw "Identity JAR not found: $identityJar" }
if ($Mode -eq 'Mode2' -and -not (Test-Path -LiteralPath $gatewayJar)) { throw "Gateway JAR not found: $gatewayJar" }

# 1. Resource Guardrails
$os = Get-CimInstance Win32_OperatingSystem
$freeRamGiB = [math]::Round($os.FreePhysicalMemory / 1MB, 3)
$freeDiskD = [math]::Round((Get-PSDrive -Name ([IO.Path]::GetPathRoot($toolingRoot).Substring(0,1))).Free / 1GB, 3)
$freeDiskC = [math]::Round((Get-PSDrive -Name ($env:SystemDrive.TrimEnd(':'))).Free / 1GB, 3)
Write-Host ("[Resource Check] Free RAM: {0:N3} GiB | System: {1:N3} GiB | State: {2:N3} GiB" -f $freeRamGiB, $freeDiskC, $freeDiskD)
if (($os.FreePhysicalMemory / 1MB) -lt $MinFreeRamGiB) {
    throw ("Resource guard: Free RAM {0:N3} GiB is below minimum {1:N3} GiB." -f $freeRamGiB, $MinFreeRamGiB)
}
if ((Get-PSDrive -Name ($env:SystemDrive.TrimEnd(':'))).Free -lt 8GB) {
    throw 'Resource guard: System drive must have at least 8 GiB free.'
}
if ($freeDiskD -lt $MinFreeDiskDGiB) {
    throw ("Resource guard: State drive free space {0:N3} GiB is below minimum {1:N3} GiB." -f $freeDiskD, $MinFreeDiskDGiB)
}

function Get-WmiProc([int]$procId) {
    if ($procId -le 0) { return $null }
    Get-CimInstance Win32_Process -Filter "ProcessId = $procId" -ErrorAction SilentlyContinue
}

function Test-ValidTrackedEntry([string]$roleKey, $entry) {
    if (-not $entry) { return $false }
    $wmi = Get-WmiProc ([int]$entry.Pid)
    if (-not $wmi) { return $false }

    $expectedExe = if ($roleKey -eq 'mysql') { $mysqldExe } else { $javaExe }
    if (-not $wmi.ExecutablePath -or ($wmi.ExecutablePath.ToLowerInvariant() -ne $expectedExe.ToLowerInvariant())) {
        return $false
    }
    if ($entry.PSObject.Properties['CreationDate'] -and $entry.CreationDate -and $wmi.CreationDate) {
        if ($wmi.CreationDate.ToUniversalTime().ToString('o') -ne [string]$entry.CreationDate) {
            return $false
        }
    }
    $cmd = [string]$wmi.CommandLine
    if ($roleKey -eq 'mysql') {
        return ($cmd -like "*$mysqlDataDir*" -and $cmd -like "*--port=$($entry.Port)*")
    } elseif ($roleKey -eq 'identity') {
        return ($cmd -like '*identity-service-0.0.1-SNAPSHOT.jar*' -and $cmd -like '*tv1-lite*')
    } elseif ($roleKey -eq 'gateway') {
        return ($cmd -like '*api-gateway-0.0.1-SNAPSHOT.jar*' -and $cmd -like '*tv1-lite*')
    }
    return $false
}

function New-TrackedEntry([string]$roleKey, [int]$listenPid, [int]$launcherPid, [int]$port) {
    $wmi = Get-WmiProc $listenPid
    if (-not $wmi) { throw "Cannot inspect started process PID $listenPid for '$roleKey'." }
    [PSCustomObject]@{
        Pid = $listenPid
        LauncherPid = $launcherPid
        ParentProcessId = [int]$wmi.ParentProcessId
        Port = $port
        Role = $roleKey
        ExecutablePath = [string]$wmi.ExecutablePath
        CreationDate = $wmi.CreationDate.ToUniversalTime().ToString('o')
        StartedAt = (Get-Date).ToString('o')
    }
}

# 2. Load and prune stale/reused PID entries
$tracked = @{}
if (Test-Path -LiteralPath $pidFile) {
    try {
        $existing = Get-Content -LiteralPath $pidFile -Raw | ConvertFrom-Json
        foreach ($prop in $existing.PSObject.Properties) {
            if (Test-ValidTrackedEntry $prop.Name $prop.Value) {
                $tracked[$prop.Name] = $prop.Value
            } else {
                Write-Host "[PID Hygiene] Pruned stale or mismatched PID entry '$($prop.Name)'."
            }
        }
    } catch {
        Write-Warning "Ignoring unreadable PID file $pidFile."
    }
}

function Test-PortOwnedOrFree([int]$port, [string]$roleKey) {
    $conn = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
    if (-not $conn) {
        if ($tracked.ContainsKey($roleKey)) { $tracked.Remove($roleKey) }
        return $false
    }
    $ownerPid = [int]$conn.OwningProcess
    if ($tracked.ContainsKey($roleKey) -and [int]$tracked[$roleKey].Pid -eq $ownerPid) {
        return $true
    }
    # Handle legacy monitor->child MySQL case if tracked launcherPid is parent of listening Pid
    if ($roleKey -eq 'mysql' -and $tracked.ContainsKey('mysql')) {
        $wmi = Get-WmiProc $ownerPid
        if ($wmi -and [int]$wmi.ParentProcessId -eq [int]$tracked['mysql'].Pid `
            -and $wmi.ExecutablePath -and ($wmi.ExecutablePath.ToLowerInvariant() -eq $mysqldExe.ToLowerInvariant()) `
            -and $wmi.CommandLine -like "*$mysqlDataDir*") {
            $tracked['mysql'] = New-TrackedEntry 'mysql' $ownerPid ([int]$tracked['mysql'].Pid) $port
            return $true
        }
    }
    $proc = Get-Process -Id $ownerPid -ErrorAction SilentlyContinue
    $pname = if ($proc) { $proc.ProcessName } else { 'unknown' }
    throw "Port conflict on ${port}: owned by PID $ownerPid ($pname), not tracked TV1 Lite '$roleKey'. Aborting without touching foreign process."
}

# 3. Verify Dedicated WSL Redis (loopback 127.0.0.1:16379)
$prevEAP = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
$ping = wsl -d $env:TV1P_DISTRO -u root -- redis-cli -p $RedisPort PING 2>$null
$ErrorActionPreference = $prevEAP
if ($LASTEXITCODE -ne 0 -or "$ping".Trim() -ne 'PONG') {
    throw "Dedicated WSL Redis is not responding on 127.0.0.1:$RedisPort. Start it before launching TV1 Lite."
}
Write-Host "[Redis] Dedicated WSL Redis PONG on 127.0.0.1:$RedisPort"

# 4. Isolated MySQL bootstrap; never reinitialize existing data.
$mysqlOwned = Test-PortOwnedOrFree -port $MySqlPort -roleKey 'mysql'
$credential = Import-Clixml -LiteralPath (Join-Path $toolingRoot 'credential.dpapi.xml')
$mysqlDbPassword = [Net.NetworkCredential]::new('', $credential.MySqlPassword).Password
$appPassword = [Net.NetworkCredential]::new('', $credential.IdentityPassword).Password
foreach ($p in @($mysqlDbPassword,$appPassword)) {
    if ($p -cnotmatch '^Aa1![A-F0-9]{48}$') { throw 'Invalid generated DB credential format.' }
}
function Invoke-LocalSql([string]$user,[string]$password,[string]$sql) {
    $prior = $env:MYSQL_PWD
    $oldPref = $ErrorActionPreference
    try {
        $env:MYSQL_PWD = $password
        $ErrorActionPreference = 'Continue'
        $argsSql = @('--no-defaults','--protocol=TCP','--host=127.0.0.1',"--port=$MySqlPort","--user=$user",'--connect-timeout=3','--batch','--raw','--skip-column-names')
        if (-not $password) { $argsSql += '--password=' }
        $rows = @($sql | & $mysqlExe @argsSql 2>$null)
        $rc = $LASTEXITCODE
        if ($rc -ne 0) { throw "MySQL authentication/query failed for $user (exit=$rc)." }
        $rows
    } finally { $env:MYSQL_PWD = $prior; $ErrorActionPreference = $oldPref }
}
function Confirm-Instance([string]$password) {
    $rows = @(Invoke-LocalSql 'root' $password 'SELECT @@port, @@datadir, CURRENT_USER();')
    if ($rows.Count -ne 1) { throw 'Unexpected database response.' }
    $fields = $rows[0] -split "`t"
    if ($fields.Count -ne 3 -or $fields[0] -ne "$MySqlPort" -or
        $fields[1].Replace('\','/').TrimEnd('/') -ne $mysqlDataDir.Replace('\','/').TrimEnd('/') -or
        $fields[2] -ne 'root@localhost') { throw 'Wrong database instance.' }
}
$fresh = -not (Test-Path -LiteralPath (Join-Path $mysqlDataDir 'mysql'))
$initMarker = Join-Path $toolingRoot 'mysql-bootstrap-complete'
if ($fresh) {
    if ($mysqlOwned -or (Test-Path $initMarker)) { throw 'Inconsistent MySQL state; do not initialize.' }
    if ((Test-Path $mysqlDataDir) -and @(Get-ChildItem -LiteralPath $mysqlDataDir -Force).Count -gt 0) { throw 'Nonempty uninitialized data directory. Preserve it for review.' }
    New-Item -ItemType Directory -Force -Path $mysqlDataDir | Out-Null
    $ErrorActionPreference = 'Continue'
    & $mysqldExe --no-defaults --initialize-insecure "--basedir=$(Split-Path $env:TV1P_MYSQL_BIN -Parent)" "--datadir=$mysqlDataDir" "--log-error=$(Join-Path $logDir 'mysql-init.log')"
    $rc = $LASTEXITCODE
    $ErrorActionPreference = 'Stop'
    if ($rc -ne 0) { throw 'MySQL initialization failed; preserve data and credential.' }
} elseif (-not (Test-Path $initMarker)) {
    throw 'Incomplete previous MySQL bootstrap. No password reset or data deletion attempted.'
}
if (-not $mysqlOwned) {
    $mysqlLog = Join-Path $logDir 'mysql-lite.log'
    $mysqlArgs = @('--no-defaults','--no-monitor',"--port=$MySqlPort",'--bind-address=127.0.0.1',
        ('"--basedir={0}"' -f (Split-Path $env:TV1P_MYSQL_BIN -Parent)),
        ('"--datadir={0}"' -f $mysqlDataDir),('"--log-error={0}"' -f $mysqlLog),
        '--innodb-buffer-pool-size=64M','--max-connections=32','--mysqlx=0','--performance-schema=OFF','--skip-log-bin')
    $mysqlProc = Start-Process -FilePath $mysqldExe -ArgumentList $mysqlArgs -PassThru -WindowStyle Hidden
    $tracked['mysql'] = New-TrackedEntry 'mysql' $mysqlProc.Id $mysqlProc.Id $MySqlPort
    $tracked | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath $pidFile -Encoding UTF8
    try {
        $ready = $false
        $bootPassword = if ($fresh) { '' } else { $mysqlDbPassword }
        for ($i=0; $i -lt 60; $i++) {
            if ($mysqlProc.HasExited) { break }
            $conn = Get-NetTCPConnection -LocalPort $MySqlPort -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
            if ($conn) {
                if ($conn.OwningProcess -ne $mysqlProc.Id) { throw 'Unexpected MySQL listener.' }
                try { Confirm-Instance $bootPassword; $ready=$true; break } catch { }
            }
            Start-Sleep -Milliseconds 500
        }
        if (-not $ready) { throw 'MySQL authenticated readiness failed. Review logs; do not reset credentials.' }
        if ($fresh) {
            Invoke-LocalSql 'root' '' "ALTER USER 'root'@'localhost' IDENTIFIED BY '$mysqlDbPassword';" | Out-Null
            Confirm-Instance $mysqlDbPassword
            Invoke-LocalSql 'root' $mysqlDbPassword 'CREATE DATABASE scentstation_identity CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;' | Out-Null
            Invoke-LocalSql 'root' $mysqlDbPassword "CREATE USER 'tv1_identity_app'@'localhost' IDENTIFIED BY '$appPassword';" | Out-Null
            $partial = @(Invoke-LocalSql 'root' $mysqlDbPassword 'SELECT IF(@@partial_revokes,1,0);')
            if ($partial.Count -ne 1 -or $partial[0] -notin @('0','1')) { throw 'Cannot determine schema grant semantics.' }
            $grantSchema = if ($partial[0] -eq '1') { '`scentstation_identity`' } else { '`scentstation\_identity`' }
            Invoke-LocalSql 'root' $mysqlDbPassword "GRANT ALL PRIVILEGES ON $grantSchema.* TO 'tv1_identity_app'@'localhost';" | Out-Null
        }
    } catch {
        if ($fresh) {
            $failure = $_
            $conn = Get-NetTCPConnection -LocalPort $MySqlPort -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
            if ($conn -and $conn.OwningProcess -eq $mysqlProc.Id) {
                foreach ($attempt in @($mysqlDbPassword,'')) {
                    try {
                        Confirm-Instance $attempt
                        $prevPwd=$env:MYSQL_PWD; $oldPref=$ErrorActionPreference
                        try {
                            $env:MYSQL_PWD=$attempt; $ErrorActionPreference='Continue'
                            $shutdownArgs=@('--no-defaults','--protocol=TCP','--host=127.0.0.1',"--port=$MySqlPort",'--user=root','--connect-timeout=3')
                            if (-not $attempt) {$shutdownArgs+='--password='}
                            & $mysqladminExe @shutdownArgs shutdown 2>$null | Out-Null
                            if ($LASTEXITCODE -eq 0) {break}
                        } finally {$env:MYSQL_PWD=$prevPwd; $ErrorActionPreference=$oldPref}
                    } catch { }
                }
            }
            Write-Warning 'Fresh bootstrap failed. Preserve state; verify MySQL has stopped before retrying.'
            throw $failure
        }
        throw
    }
}
Confirm-Instance $mysqlDbPassword
$appCheck = @(Invoke-LocalSql 'tv1_identity_app' $appPassword 'USE scentstation_identity; SELECT CURRENT_USER(), DATABASE();')
if ($appCheck.Count -ne 1 -or $appCheck[0] -ne "tv1_identity_app@localhost`tscentstation_identity") { throw 'Identity DB credential failed.' }
if ($fresh) { [IO.File]::WriteAllText($initMarker,'complete') }
Write-Host '[PASS] Isolated MySQL and dedicated Identity database account verified'

# 5. Prepare shared runtime env
if ([string]::IsNullOrWhiteSpace($JwtSecret)) {
    $JwtSecret = ([System.Net.NetworkCredential]::new('', (Import-Clixml -LiteralPath (Join-Path $env:TV1P_STATE 'credential.dpapi.xml')).JwtFallback).Password)
}
$env:JAVA_TOOL_OPTIONS = $null
$env:DB_URL = "jdbc:mysql://127.0.0.1:${MySqlPort}/scentstation_identity?createDatabaseIfNotExist=true"
$identityDbCredential = Import-Clixml -LiteralPath (Join-Path $env:TV1P_STATE 'credential.dpapi.xml')
$env:DB_USERNAME = 'tv1_identity_app'
$env:DB_PASSWORD = [Net.NetworkCredential]::new('', $identityDbCredential.IdentityPassword).Password
$env:REDIS_HOST = '127.0.0.1'
$env:REDIS_PORT = "$RedisPort"
$env:JWT_SECRET = $JwtSecret
$env:INTERNAL_SERVICE_KEY = $InternalServiceKey
$env:TV1_DOCS_USERNAME = $DocsUsername
$env:TV1_DOCS_PASSWORD_HASH = $DocsPasswordHash

$gcFlag = if ($GcMode -eq 'Serial') { '-XX:+UseSerialGC' } else { '-XX:+UseG1GC' }

# 6. Start Identity Service (tv1-lite profile)
$idOwned = Test-PortOwnedOrFree -port $IdentityPort -roleKey 'identity'
if (-not $idOwned) {
    $env:SERVER_PORT = "$IdentityPort"
    $idOut = Join-Path $logDir 'identity-lite.out.log'
    $idErr = Join-Path $logDir 'identity-lite.err.log'
    $idArgs = @(
        '-Xms64m',
        '-Xmx256m',
        '-XX:ActiveProcessorCount=2',
        $gcFlag,
        ('"-Djava.io.tmpdir={0}"' -f $javaTemp),
        '-jar', ('"{0}"' -f $identityJar),
        '--spring.profiles.active=tv1-lite'
    )
    $idProc = Start-Process -FilePath $javaExe -ArgumentList $idArgs -RedirectStandardOutput $idOut -RedirectStandardError $idErr -PassThru -WindowStyle Hidden
    $tracked['identity'] = New-TrackedEntry 'identity' $idProc.Id $idProc.Id $IdentityPort
    $tracked | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath $pidFile -Encoding UTF8

    $idUp = $false
    for ($i = 0; $i -lt 120; $i++) {
        if ($idProc.HasExited) { throw "Identity Service exited early (code $($idProc.ExitCode)). Check $idOut" }
        try {
            $h = Invoke-RestMethod -Uri "http://127.0.0.1:$IdentityPort/actuator/health" -TimeoutSec 2
            if ($h.status -eq 'UP') { $idUp = $true; break }
        } catch {}
        Start-Sleep -Milliseconds 500
    }
    if (-not $idUp) { throw "Identity Service health check timed out. Check $idOut" }
    Write-Host "[Identity] UP on 127.0.0.1:$IdentityPort (PID $($idProc.Id), GC=$GcMode)"
} else {
    Write-Host "[Identity] ALREADY RUNNING on 127.0.0.1:$IdentityPort (PID $($tracked['identity'].Pid))"
}

# 7. Start API Gateway (Mode2 only, tv1-lite profile)
$env:DB_URL = $null
$env:DB_USERNAME = $null
$env:DB_PASSWORD = $null
if ($Mode -eq 'Mode2') {
    $gwOwned = Test-PortOwnedOrFree -port $GatewayPort -roleKey 'gateway'
    if (-not $gwOwned) {
        $env:SERVER_PORT = "$GatewayPort"
        $env:IDENTITY_SERVICE_URL = "http://127.0.0.1:$IdentityPort"
        $gwOut = Join-Path $logDir 'gateway-lite.out.log'
        $gwErr = Join-Path $logDir 'gateway-lite.err.log'
        $gwArgs = @(
            '-Xms64m',
            '-Xmx192m',
            '-XX:ActiveProcessorCount=2',
            $gcFlag,
            '-Dreactor.netty.ioWorkerCount=2',
            '-Dreactor.netty.pool.maxConnections=64',
            ('"-Djava.io.tmpdir={0}"' -f $javaTemp),
            '-jar', ('"{0}"' -f $gatewayJar),
            '--spring.profiles.active=tv1-lite'
        )
        $gwProc = Start-Process -FilePath $javaExe -ArgumentList $gwArgs -RedirectStandardOutput $gwOut -RedirectStandardError $gwErr -PassThru -WindowStyle Hidden
        $tracked['gateway'] = New-TrackedEntry 'gateway' $gwProc.Id $gwProc.Id $GatewayPort
        $tracked | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath $pidFile -Encoding UTF8

        $gwUp = $false
        for ($i = 0; $i -lt 120; $i++) {
            if ($gwProc.HasExited) { throw "API Gateway exited early (code $($gwProc.ExitCode)). Check $gwOut" }
            try {
                $h = Invoke-RestMethod -Uri "http://127.0.0.1:$GatewayPort/actuator/health" -TimeoutSec 2
                if ($h.status -eq 'UP') { $gwUp = $true; break }
            } catch {}
            Start-Sleep -Milliseconds 500
        }
        if (-not $gwUp) { throw "API Gateway health check timed out. Check $gwOut" }
        Write-Host "[Gateway] UP on 127.0.0.1:$GatewayPort (PID $($gwProc.Id), GC=$GcMode)"
    } else {
        Write-Host "[Gateway] ALREADY RUNNING on 127.0.0.1:$GatewayPort (PID $($tracked['gateway'].Pid))"
    }
}

$alreadyAll = $mysqlOwned -and $idOwned -and (($Mode -eq 'Mode1') -or $gwOwned)
if ($alreadyAll) {
    Write-Host "`n[TV1 Lite] ALREADY RUNNING ($Mode) - no duplicate processes started."
}

# Save active runtime coordinates for Test-TV1-Lite.ps1
$runtimeVault = (Join-Path $env:TV1P_STATE 'runtime.dpapi.xml')
$runtimeTemp = "$runtimeVault.$([guid]::NewGuid().ToString('N')).tmp"

try {
    [PSCustomObject]@{
        InternalServiceKey = ConvertTo-SecureString $InternalServiceKey -AsPlainText -Force
        DocsPassword = ConvertTo-SecureString $DocsPassword -AsPlainText -Force
    } | Export-Clixml -LiteralPath $runtimeTemp -NoClobber

    if (Test-Path -LiteralPath $runtimeVault) {
        if ((Get-Item -LiteralPath $runtimeVault).Attributes -band [IO.FileAttributes]::ReparsePoint) {
            throw "Unsafe runtime credential path."
        }
        [IO.File]::Replace($runtimeTemp,$runtimeVault,("$runtimeVault.previous.$([guid]::NewGuid().ToString('N')).xml"))
    } else {
        [IO.File]::Move($runtimeTemp,$runtimeVault)
    }
}
finally {
    if (Test-Path -LiteralPath $runtimeTemp) {
        Remove-Item -LiteralPath $runtimeTemp
    }
}

[PSCustomObject]@{
    Mode = $Mode
    GcMode = $GcMode
    MySqlPort = $MySqlPort
    IdentityPort = $IdentityPort
    GatewayPort = $GatewayPort
    RedisPort = $RedisPort
    DocsUsername = $DocsUsername
} | ConvertTo-Json | Set-Content -LiteralPath $envFile -Encoding UTF8

# 8. Report live RAM summary
Write-Host "`n=== TV1 Lite Active Processes ==="
foreach ($k in $tracked.Keys) {
    $entry = $tracked[$k]
    $p = Get-Process -Id $entry.Pid -ErrorAction SilentlyContinue
    if ($p) {
        Write-Host ("{0,-10} PID={1,-6} Port={2,-6} WS={3,6:N1} MiB  Private={4,6:N1} MiB  Threads={5}" -f `
            $k, $p.Id, $entry.Port, ($p.WorkingSet64/1MB), ($p.PrivateMemorySize64/1MB), $p.Threads.Count)
    }
}

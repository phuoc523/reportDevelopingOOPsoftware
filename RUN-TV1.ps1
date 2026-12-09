# Windows PowerShell 5.1; TV1 native local development only.
[CmdletBinding()]
param(
    [ValidateSet('Check','Start','Test','Stop')][string]$Action = 'Start',
    [string]$JavaHome,
    [string]$MavenHome,
    [string]$MySqlBin,
    [string]$RedisDistro = 'TV1-Portable-Redis',
    [string]$StateRoot,
    [switch]$Build
)
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path -LiteralPath $PSScriptRoot).Path
$impl = Join-Path $repo 'scripts\tv1-portable'
if ($env:OS -ne 'Windows_NT' -or $PSVersionTable.PSEdition -ne 'Desktop') { throw 'Use Windows PowerShell 5.1 (powershell.exe).' }
if ($RedisDistro -notmatch '^[A-Za-z0-9][A-Za-z0-9_.-]*$' -or $RedisDistro -match '^docker-desktop') { throw 'Specify a dedicated Redis WSL distribution, not Docker.' }
$sha = [Security.Cryptography.SHA256]::Create()
try { $key = [BitConverter]::ToString($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($repo.ToLowerInvariant()))).Replace('-','').Substring(0,16) } finally { $sha.Dispose() }
if (-not $StateRoot) { $StateRoot = Join-Path $env:LOCALAPPDATA "ScentStation-TV1-Portable\$key" }
$state = [IO.Path]::GetFullPath($StateRoot)
if ($state -notmatch '^[A-Za-z]:\\' -or $state -eq [IO.Path]::GetPathRoot($state)) { throw 'StateRoot must be a local subdirectory.' }
if ($state.StartsWith($repo.TrimEnd('\')+'\',[StringComparison]::OrdinalIgnoreCase) -or $state -eq $repo) { throw 'Keep runtime and credentials outside the repository.' }
if ($state -match '[\r\n"*?\[\]]') { throw 'Unsupported state path characters.' }
$drive = [IO.DriveInfo]::new([IO.Path]::GetPathRoot($state))
if ($drive.DriveFormat -ne 'NTFS') { throw 'StateRoot must be on NTFS for credential ACL protection.' }
for ($ancestor=$state; $ancestor; $ancestor=Split-Path $ancestor -Parent) {
    if ((Test-Path -LiteralPath $ancestor) -and ((Get-Item -LiteralPath $ancestor -Force).Attributes -band [IO.FileAttributes]::ReparsePoint)) { throw 'State path traverses a reparse point.' }
    if ($ancestor -eq [IO.Path]::GetPathRoot($ancestor)) { break }
}
$stateMarker = Join-Path $state 'portable-owner.json'
$vault = Join-Path $state 'credential.dpapi.xml'
$identityJar = Join-Path $repo 'services\identity-service\target\identity-service-0.0.1-SNAPSHOT.jar'
$gatewayJar = Join-Path $repo 'services\api-gateway\target\api-gateway-0.0.1-SNAPSHOT.jar'
$sid = [Security.Principal.WindowsIdentity]::GetCurrent().User
function Resolve-Binary([string]$name,[string[]]$candidates) {
    foreach ($candidate in $candidates) {
        if ($candidate -and (Test-Path -LiteralPath $candidate -PathType Leaf)) { return (Resolve-Path -LiteralPath $candidate).Path }
    }
    $cmd = Get-Command $name -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($cmd) { return $cmd.Source }
    throw "Cannot find $name. Install prerequisites or pass explicit path options."
}
function Optional-Bin([string]$basePath,[string]$file) { if ($basePath) { Join-Path $basePath "bin\$file" } }
function Assert-Resources {
    $ram = (Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory / 1MB
    $systemFree = (Get-PSDrive -Name ($env:SystemDrive.TrimEnd(':'))).Free / 1GB
    $dataFree = (Get-PSDrive -Name ($state.Substring(0,1))).Free / 1GB
    Write-Host ('Free RAM {0:N3} GiB | System {1:N3} GiB | State {2:N3} GiB' -f $ram,$systemFree,$dataFree)
    if ($ram -lt 2.5 -or $systemFree -lt 8 -or $dataFree -lt 2) { throw 'RESOURCE BLOCKED. Close other applications; do not lower safeguards.' }
}
function Assert-PortsFree {
    $used = @(Get-NetTCPConnection -State Listen | Where-Object {$_.LocalPort -in @(8081,8088,13308)})
    if ($used.Count) { $used | Format-Table LocalPort,OwningProcess | Out-Host; throw 'Core ports occupied. Do not start a second runtime. Use the original launcher to stop the original instance.' }
}
function Assert-PrivateState {
    $item = Get-Item -LiteralPath $state
    if ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'State directory is a reparse point.' }
    $acl = Get-Acl -LiteralPath $state
    if (-not $acl.AreAccessRulesProtected) { throw 'State ACL must be protected.' }
    foreach ($rule in $acl.Access) {
        if ($rule.IdentityReference.Translate([Security.Principal.SecurityIdentifier]).Value -notin @($sid.Value,'S-1-5-18')) { throw 'Unexpected state ACL.' }
    }
    foreach ($child in @(Get-ChildItem -LiteralPath $state -Force)) {
        if ($child.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'Unsafe state entry.' }
    }
    if (-not (Test-Path -LiteralPath $stateMarker)) { throw 'Unrecognized state directory. Choose a new empty StateRoot; do not delete existing data.' }
    $owner = Get-Content -LiteralPath $stateMarker -Raw | ConvertFrom-Json
    if ($owner.Repository -ne $repo -or $owner.Sid -ne $sid.Value -or $owner.RedisDistro -ne $RedisDistro) { throw 'State belongs to another repo, user or distro.' }
    if (-not (Test-Path -LiteralPath $vault)) { throw 'Missing credential vault. Do not recreate over existing data.' }
}
function New-SecretHex {
    $bytes = New-Object byte[] 24
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    'Aa1!' + [BitConverter]::ToString($bytes).Replace('-','')
}
function New-SecretBase64 {
    $bytes = New-Object byte[] 48
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    [Convert]::ToBase64String($bytes)
}
function New-CredentialVault {
    if (Test-Path -LiteralPath $state) { throw 'Refusing to overwrite state.' }
    New-Item -ItemType Directory -Path $state -Force | Out-Null
    $acl = New-Object Security.AccessControl.DirectorySecurity
    $acl.SetAccessRuleProtection($true,$false)
    $acl.SetOwner($sid)
    foreach ($who in @($sid,[Security.Principal.SecurityIdentifier]::new('S-1-5-18'))) {
        $rule = [Security.AccessControl.FileSystemAccessRule]::new($who,'FullControl','ContainerInherit,ObjectInherit','None','Allow')
        $acl.AddAccessRule($rule)
    }
    Set-Acl -LiteralPath $state -AclObject $acl
    # Use Spring Security's own BCrypt implementation from the packaged Identity JAR.
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $hashDir = Join-Path $state 'hash-tool'
    New-Item -ItemType Directory -Path $hashDir | Out-Null
    $zip = [IO.Compression.ZipFile]::OpenRead($identityJar)
    try {
        $libs = @($zip.Entries | Where-Object {$_.FullName -match '^BOOT-INF/lib/(spring-security-crypto|spring-jcl)-[^/]+\.jar$'})
        if (@($libs | Where-Object {$_.Name -like 'spring-security-crypto-*'}).Count -ne 1 -or @($libs | Where-Object {$_.Name -like 'spring-jcl-*'}).Count -ne 1) { throw 'Required Spring BCrypt libraries not found in Identity JAR.' }
        foreach ($lib in $libs) { [IO.Compression.ZipFileExtensions]::ExtractToFile($lib,(Join-Path $hashDir $lib.Name)) }
    } finally { $zip.Dispose() }
    $password = New-SecretHex
    $hashSource = Join-Path $hashDir 'Tv1Hash.java'
    @'
import java.io.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
class Tv1Hash {
    public static void main(String[] args) throws Exception {
        String p = new BufferedReader(new InputStreamReader(System.in)).readLine();
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        String h = encoder.encode(p);
        if (!encoder.matches(p,h)) throw new IllegalStateException("BCrypt verification failed");
        System.out.println(h);
    }
}
'@ | Set-Content -LiteralPath $hashSource -Encoding ASCII
    $priorPref=$ErrorActionPreference
    try {
        $ErrorActionPreference='Continue'
        $hash = @($password | & $java -cp (Join-Path $hashDir '*') $hashSource 2>$null)
        $rc=$LASTEXITCODE
    } finally { $ErrorActionPreference=$priorPref }
    if ($rc -ne 0 -or $hash.Count -ne 1 -or $hash[0] -cnotmatch '^\$2[aby]\$\d{2}\$[./A-Za-z0-9]{53}$') { throw 'BCrypt generation failed. No database initialized.' }
    $values = [ordered]@{ MySqlPassword=(New-SecretHex); IdentityPassword=(New-SecretHex); JwtSecret=(New-SecretBase64); JwtFallback=(New-SecretBase64); InternalServiceKey=(New-SecretHex); DocsPassword=$password; DocsPasswordHash=$hash[0] }
    $protected=[ordered]@{}
    foreach ($k in $values.Keys) { $protected[$k]=ConvertTo-SecureString $values[$k] -AsPlainText -Force }
    [PSCustomObject]$protected | Export-Clixml -LiteralPath $vault -NoClobber
    $readback=Import-Clixml -LiteralPath $vault
    foreach ($k in $values.Keys) { if ([Net.NetworkCredential]::new('', $readback.$k).Password -cne $values[$k]) { throw 'DPAPI verification failed.' } }
    [PSCustomObject]@{Repository=$repo;Sid=$sid.Value;RedisDistro=$RedisDistro} | ConvertTo-Json | Set-Content -LiteralPath $stateMarker -Encoding UTF8
    Write-Host '[PASS] Private state and new DPAPI credentials created (no passwords printed)'
}
function Invoke-Child([string]$name) {
    & powershell.exe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $impl $name)
    if ($LASTEXITCODE -ne 0) { throw "$name failed (exit=$LASTEXITCODE). Preserve runtime and logs." }
}
function Get-RedisPing {
    $old=$ErrorActionPreference
    try { $ErrorActionPreference='Continue'; $out=@(& wsl.exe -d $RedisDistro -u root -- redis-cli -h 127.0.0.1 -p 16379 PING 2>$null); if ($LASTEXITCODE -eq 0 -and ($out -join '').Trim() -eq 'PONG') { return $true }; return $false } finally {$ErrorActionPreference=$old}
}
function Confirm-RedisEndpoint {
    # Compare server run_id via WSL and via the Windows TCP forwarding endpoint.
    $old=$ErrorActionPreference
    try { $ErrorActionPreference='Continue'; $linux=@(& wsl.exe -d $RedisDistro -u root -- redis-cli -p 16379 --raw INFO server 2>$null); $rc=$LASTEXITCODE } finally {$ErrorActionPreference=$old}
    if ($rc -ne 0) { throw 'Cannot read dedicated Redis server identity.' }
    $id=[regex]::Match(($linux -join "`n"),'(?m)^run_id:([0-9a-f]{40})\s*$')
    if (-not $id.Success) { throw 'Cannot identify Redis instance.' }
    $tcp=[Net.Sockets.TcpClient]::new()
    try {
        $task=$tcp.ConnectAsync('127.0.0.1',16379)
        if (-not $task.Wait(3000)) { throw 'Windows Redis endpoint timeout.' }
        $stream=$tcp.GetStream(); $stream.ReadTimeout=3000; $stream.WriteTimeout=3000
        $payload=[Text.Encoding]::ASCII.GetBytes("*2`r`n`$4`r`nINFO`r`n`$6`r`nserver`r`n")
        $stream.Write($payload,0,$payload.Length)
        $reader=[IO.StreamReader]::new($stream,[Text.Encoding]::ASCII)
        try {
            $head=$reader.ReadLine()
            if ($head -notmatch '^\$\d+$') { throw 'Unexpected Redis response.' }
            $count=[int]$head.Substring(1)
            if ($count -lt 1 -or $count -gt 65536) { throw 'Unexpected Redis response length.' }
            $buf=New-Object char[] $count; $pos=0
            while ($pos -lt $count) { $n=$reader.Read($buf,$pos,$count-$pos); if ($n -le 0) {throw 'Incomplete Redis response.'}; $pos+=$n }
            $win=[regex]::Match((-join $buf),'(?m)^run_id:([0-9a-f]{40})\s*$')
            if (-not $win.Success -or $win.Groups[1].Value -ne $id.Groups[1].Value) { throw 'Windows Redis belongs to a different instance.' }
        } finally {$reader.Dispose()}
    } finally {$tcp.Dispose()}
}
function Start-DedicatedRedis {
    if (-not (Get-RedisPing)) {
        if (Get-NetTCPConnection -State Listen -LocalPort 16379 -ErrorAction SilentlyContinue) { throw 'Redis port occupied by an unknown process.' }
        & wsl.exe -d $RedisDistro -u root -- sh -c 'test -x /usr/bin/redis-server && test -x /usr/bin/redis-cli && test -r /etc/redis/redis.conf && id redis >/dev/null && command -v runuser >/dev/null'
        if ($LASTEXITCODE -ne 0) { throw 'Install redis-server in your dedicated WSL distribution first.' }
        Start-Process wsl.exe -ArgumentList @('-d',$RedisDistro,'-u','root','--','runuser','-u','redis','--','/usr/bin/redis-server','/etc/redis/redis.conf','--bind','127.0.0.1','--port','16379','--protected-mode','yes','--maxmemory','48mb','--maxmemory-policy','noeviction','--daemonize','no','--supervised','no')
        $ready=$false
        for ($i=0;$i -lt 30;$i++) { if (Get-RedisPing) {$ready=$true;break}; Start-Sleep -Milliseconds 500 }
        if (-not $ready) {throw 'Dedicated Redis failed to start.'}
    }
    Confirm-RedisEndpoint
    $config = @(& wsl.exe -d $RedisDistro -u root -- redis-cli -p 16379 --raw CONFIG GET bind protected-mode maxmemory maxmemory-policy)
    if ($LASTEXITCODE -ne 0 -or $config.Count -ne 8) { throw 'Cannot verify dedicated Redis configuration.' }
    $settings=@{};for($i=0;$i -lt $config.Count;$i+=2){$settings[$config[$i].Trim()]=$config[$i+1].Trim()}
    if ($settings['bind'] -ne '127.0.0.1' -or $settings['protected-mode'] -ne 'yes' -or $settings['maxmemory'] -ne '50331648' -or $settings['maxmemory-policy'] -ne 'noeviction') {throw 'Redis config does not match TV1 dedicated fixture.'}
    Write-Host '[PASS] Dedicated Redis and Windows endpoint match'
}
# Syntax-check all shipped scripts on the target PowerShell before any runtime changes.
foreach ($f in @((Get-Item -LiteralPath $PSCommandPath)) + @(Get-ChildItem -LiteralPath $impl -Filter '*.ps1' -File)) {
    $tokens=$null;$errors=$null
    [System.Management.Automation.Language.Parser]::ParseFile($f.FullName,[ref]$tokens,[ref]$errors) | Out-Null
    if ($errors.Count) { $errors | Out-Host; throw "Syntax errors in $($f.Name)." }
}
Write-Host '[PASS] Portable script syntax checks'
if (-not (Test-Path (Join-Path $repo 'services\identity-service\pom.xml')) -or -not (Test-Path (Join-Path $repo 'services\api-gateway\pom.xml'))) {throw 'Extract package into the ScentStation repository root.'}
# The state path must be held constant for each action. A mutex serializes invocations.
$mutex=[Threading.Mutex]::new($false,"Local\ScentStation-TV1-Portable-$key")
$locked=$false
$names=@('TV1P_STATE','TV1P_REPO','TV1P_JAVA','TV1P_MYSQL_BIN','TV1P_DISTRO','JAVA_HOME','MAVEN_OPTS')
$saved=@{};foreach ($n in $names) {$saved[$n]=[Environment]::GetEnvironmentVariable($n,'Process')}
try {
    $locked=$mutex.WaitOne(0)
    if (-not $locked) {throw 'Another portable launcher is running.'}
    Write-Host "Repo: $repo`nPrivate state: $state"
    $java=Resolve-Binary 'java.exe' @((Optional-Bin $JavaHome 'java.exe'),(Optional-Bin $env:JAVA_HOME 'java.exe'))
    $jdk=Split-Path (Split-Path $java -Parent) -Parent
    if (-not (Test-Path (Join-Path $jdk 'bin\javac.exe'))) {throw 'JDK 21 required, not a standalone JRE.'}
    $oldPref=$ErrorActionPreference
    try {$ErrorActionPreference='Continue';$version=(& $java -version 2>&1 | Out-String);$rc=$LASTEXITCODE}finally{$ErrorActionPreference=$oldPref}
    if ($rc -ne 0 -or $version -notmatch 'version "21(?:\.|\")') {throw 'JDK 21 required. Pass -JavaHome.'}
    $defaultMysql=Join-Path $env:ProgramFiles 'MySQL\MySQL Server 8.0\bin\mysqld.exe'
    $givenMysql=if($MySqlBin){Join-Path $MySqlBin 'mysqld.exe'}
    $mysqld=Resolve-Binary 'mysqld.exe' @($givenMysql,(Optional-Bin $env:MYSQL_HOME 'mysqld.exe'),$defaultMysql)
    $mysqlBinResolved=Split-Path $mysqld -Parent
    foreach($n in @('mysql.exe','mysqladmin.exe')) {if(-not(Test-Path (Join-Path $mysqlBinResolved $n))){throw "Missing $n in MySQL bin."}}
    $ver=(& $mysqld --no-defaults --version | Out-String)
    if ($LASTEXITCODE -ne 0 -or $ver -notmatch '\b8\.0\.\d+\b') {throw 'This package targets MySQL Server 8.0.'}
    $env:TV1P_STATE=$state;$env:TV1P_REPO=$repo;$env:TV1P_JAVA=$java;$env:TV1P_MYSQL_BIN=$mysqlBinResolved;$env:TV1P_DISTRO=$RedisDistro
    Write-Host "Java: $java`nMySQL: $mysqlBinResolved`nRedis distro: $RedisDistro"
    if ($Action -in @('Check','Start')) {
        Get-Command wsl.exe -CommandType Application -ErrorAction Stop | Out-Null
        $distros=@(& wsl.exe --list --quiet | ForEach-Object {($_ -replace "`0",'').Trim()} | Where-Object {$_})
        if ($LASTEXITCODE -ne 0 -or $RedisDistro -notin $distros) {throw 'Dedicated Redis WSL distribution is not installed. See README-TV1-PORTABLE.md.'}
    }
    if ($Action -eq 'Check') {
        Assert-Resources
        Write-Host "Identity JAR: $(Test-Path $identityJar) | Gateway JAR: $(Test-Path $gatewayJar)"
        if ($Build -or -not(Test-Path $identityJar) -or -not(Test-Path $gatewayJar)) {
            $mvnCheck=Resolve-Binary 'mvn.cmd' @((Optional-Bin $MavenHome 'mvn.cmd'),(Optional-Bin $env:MAVEN_HOME 'mvn.cmd'),(Optional-Bin $env:M2_HOME 'mvn.cmd'),(Join-Path $repo 'mvnw.cmd'))
            Write-Host "Maven: $mvnCheck"
        }
        if(Test-Path $state){Assert-PrivateState}
        Write-Host '[PASS] Preflight only; no services or credentials changed.'
        return
    }
    if ($Action -in @('Test','Stop')) {
        Assert-PrivateState
        if ($Action -eq 'Test') {
            $pidPath=Join-Path $state 'test-logs\tv1-lite-pids.json'
            if (-not(Test-Path $pidPath)) {throw 'No tracked portable runtime.'}
            $track=Get-Content -LiteralPath $pidPath -Raw | ConvertFrom-Json
            foreach ($role in @('identity','gateway','mysql')) {
                if (-not $track.PSObject.Properties[$role]) {throw "Missing tracked role $role"}
                $entry=$track.$role
                $proc=Get-CimInstance Win32_Process -Filter "ProcessId = $([int]$entry.Pid)"
                if (-not $proc -or $proc.CreationDate.ToUniversalTime().ToString('o') -ne $entry.CreationDate -or $proc.ExecutablePath -ne $entry.ExecutablePath) {throw "Stale process metadata: $role"}
                $conn=Get-NetTCPConnection -LocalPort ([int]$entry.Port) -State Listen -ErrorAction SilentlyContinue | Where-Object {$_.OwningProcess -eq [int]$entry.Pid}
                if (-not $conn) {throw "Missing owned listener: $role"}
            }
            Invoke-Child 'Test-TV1-Lite.ps1'
        } else { Invoke-Child 'Stop-TV1-Lite.ps1'; Write-Host 'Redis left running intentionally; no shared WSL services stopped.' }
        return
    }
    Assert-Resources; Assert-PortsFree
    if (Test-Path -LiteralPath $state) { Assert-PrivateState }
    if ($Build -or -not(Test-Path $identityJar) -or -not(Test-Path $gatewayJar)) {
        $mvn=Resolve-Binary 'mvn.cmd' @((Optional-Bin $MavenHome 'mvn.cmd'),(Optional-Bin $env:MAVEN_HOME 'mvn.cmd'),(Optional-Bin $env:M2_HOME 'mvn.cmd'),(Join-Path $repo 'mvnw.cmd'))
        $env:JAVA_HOME=$jdk;$env:MAVEN_OPTS='-Xms64m -Xmx512m'
        foreach ($service in @('identity-service','api-gateway')) {
            Assert-Resources
            & $mvn -B -ntp -f (Join-Path $repo "services\$service\pom.xml") package
            if ($LASTEXITCODE -ne 0) {throw "Build failed: $service"}
        }
    }
    Assert-Resources; Assert-PortsFree
    if (-not(Test-Path $state)) {New-CredentialVault}
    Assert-PrivateState
    Start-DedicatedRedis
    Assert-Resources; Assert-PortsFree
    Invoke-Child 'Start-TV1-Lite.ps1'
    Invoke-Child 'Test-TV1-Lite.ps1'
    Write-Host '[PASS] Portable TV1 start and smoke test completed.'
} finally {
    foreach($n in $names){[Environment]::SetEnvironmentVariable($n,$saved[$n],'Process')}
    if($locked){$mutex.ReleaseMutex()};$mutex.Dispose()
}

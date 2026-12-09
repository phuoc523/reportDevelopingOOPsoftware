[CmdletBinding()]
param()

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
if (-not $env:TV1P_STATE -or -not $env:TV1P_REPO) { throw 'Use RUN-TV1.ps1, not this internal script.' }

$envFile = (Join-Path $env:TV1P_STATE 'test-logs\tv1-lite-env.json')
if (-not (Test-Path -LiteralPath $envFile)) {
    throw "TV1 Lite runtime env not found ($envFile). Run Start-TV1-Lite.ps1 first."
}
$cfg = Get-Content -LiteralPath $envFile -Raw | ConvertFrom-Json
$runtimeSecrets = Import-Clixml -LiteralPath (Join-Path $env:TV1P_STATE 'runtime.dpapi.xml')

$cfg | Add-Member -NotePropertyName InternalServiceKey -NotePropertyValue (
    [System.Net.NetworkCredential]::new('', $runtimeSecrets.InternalServiceKey).Password
) -Force

$cfg | Add-Member -NotePropertyName DocsPassword -NotePropertyValue (
    [System.Net.NetworkCredential]::new('', $runtimeSecrets.DocsPassword).Password
) -Force
$idUrl = "http://127.0.0.1:$($cfg.IdentityPort)"
$gwUrl = "http://127.0.0.1:$($cfg.GatewayPort)"
$baseUrl = if ($cfg.Mode -eq 'Mode2') { $gwUrl } else { $idUrl }

$results = [System.Collections.Generic.List[object]]::new()
function Add-Check($name, $passed, $detail) {
    $results.Add([PSCustomObject]@{ Check = $name; Passed = $passed; Detail = $detail })
    $tag = if ($passed) { 'PASS' } else { 'FAIL' }
    Write-Host "[$tag] $name - $detail"
}

# 1. Health endpoints
$idHealth = Invoke-RestMethod -Uri "$idUrl/actuator/health" -TimeoutSec 5
Add-Check 'Identity Health' ($idHealth.status -eq 'UP') "status=$($idHealth.status)"
if ($cfg.Mode -eq 'Mode2') {
    $gwHealth = Invoke-RestMethod -Uri "$gwUrl/actuator/health" -TimeoutSec 5
    Add-Check 'Gateway Health' ($gwHealth.status -eq 'UP') "status=$($gwHealth.status)"
}

# 2. Actuator Prometheus requires authentication (401)
$promCode = 0
try {
    Invoke-WebRequest -Uri "$idUrl/actuator/prometheus" -UseBasicParsing -TimeoutSec 5 | Out-Null
    $promCode = 200
} catch {
    if ($_.Exception.Response) { $promCode = [int]$_.Exception.Response.StatusCode }
}
Add-Check 'Actuator Prometheus Auth Guard' ($promCode -eq 401) "HTTP $promCode without auth"

# 3. Gateway OpenAPI Identity check (Mode2): 401 without auth, 200 with Basic auth
if ($cfg.Mode -eq 'Mode2') {
    $unauthDocs = 0
    try {
        Invoke-WebRequest -Uri "$gwUrl/openapi/identity" -UseBasicParsing -TimeoutSec 5 | Out-Null
        $unauthDocs = 200
    } catch {
        if ($_.Exception.Response) { $unauthDocs = [int]$_.Exception.Response.StatusCode }
    }
    Add-Check 'Swagger Security (No Auth Rejected)' ($unauthDocs -eq 401) "HTTP $unauthDocs"

    $basicToken = [Convert]::ToBase64String([System.Text.Encoding]::ASCII.GetBytes("$($cfg.DocsUsername):$($cfg.DocsPassword)"))
    $spec = Invoke-RestMethod -Uri "$gwUrl/openapi/identity" -Headers @{ Authorization = "Basic $basicToken" } -TimeoutSec 10
    $pathCount = ($spec.paths.PSObject.Properties | Measure-Object).Count
    $hasInternal = @($spec.paths.PSObject.Properties.Name | Where-Object { $_ -like '/internal/*' }).Count -gt 0
    Add-Check 'Gateway OpenAPI Identity' ($pathCount -eq 40 -and -not $hasInternal) "paths=$pathCount internalExposed=$hasInternal"
}

# 4. Register, Login, /me, Introspection, Internal Route Block, Logout + Revocation
$fixturePassword = 'Aa1!' + [guid]::NewGuid().ToString('N')
$uname = 'tv1lite_' + [guid]::NewGuid().ToString('N').Substring(0, 8)
$regResp = Invoke-RestMethod -Method Post -Uri "$baseUrl/api/auth/register" -ContentType 'application/json' -Body (@{
    username = $uname
    email = "$uname@scentstation.local"
    password = $fixturePassword
    fullName = 'TV1 Lite Test'
} | ConvertTo-Json)
Add-Check 'Customer Register' (-not [string]::IsNullOrWhiteSpace($regResp.token)) "user=$uname"

$loginResp = Invoke-RestMethod -Method Post -Uri "$baseUrl/api/auth/login" -ContentType 'application/json' -Body (@{
    username = $uname
    password = $fixturePassword
} | ConvertTo-Json)
$token = $loginResp.token
Add-Check 'Customer Login' ((-not [string]::IsNullOrWhiteSpace($token)) -and $loginResp.role -eq 'CUSTOMER') "role=$($loginResp.role)"

$meResp = Invoke-RestMethod -Method Get -Uri "$baseUrl/api/auth/me" -Headers @{ Authorization = "Bearer $token" }
Add-Check 'Authenticated /me' ($meResp.username -eq $uname) "username=$($meResp.username)"

# Introspection without service key -> 403
$introNoKey = 0
try {
    Invoke-WebRequest -Method Post -Uri "$idUrl/internal/auth/introspect" -Headers @{ Authorization = "Bearer $token" } -UseBasicParsing | Out-Null
    $introNoKey = 200
} catch {
    if ($_.Exception.Response) { $introNoKey = [int]$_.Exception.Response.StatusCode }
}
Add-Check 'Introspect Missing Key Rejected' ($introNoKey -eq 403) "HTTP $introNoKey"

# Introspection with service key -> 200
$introOk = Invoke-RestMethod -Method Post -Uri "$idUrl/internal/auth/introspect" -Headers @{
    Authorization = "Bearer $token"
    'X-Internal-Service-Key' = $cfg.InternalServiceKey
}
Add-Check 'Introspect Valid Key' ($introOk.username -eq $uname) "id=$($introOk.id)"

# Gateway blocks /internal/** -> 404
if ($cfg.Mode -eq 'Mode2') {
    $gwInternal = 0
    try {
        Invoke-WebRequest -Method Post -Uri "$gwUrl/internal/auth/introspect" -Headers @{ Authorization = "Bearer $token" } -UseBasicParsing | Out-Null
        $gwInternal = 200
    } catch {
        if ($_.Exception.Response) { $gwInternal = [int]$_.Exception.Response.StatusCode }
    }
    Add-Check 'Gateway Blocks Internal Route' ($gwInternal -eq 404) "HTTP $gwInternal"
}

# Logout -> 204, then /me with revoked token -> 401
$logoutResp = Invoke-WebRequest -Method Post -Uri "$baseUrl/api/auth/logout" -Headers @{ Authorization = "Bearer $token" } -UseBasicParsing
Add-Check 'Logout' ($logoutResp.StatusCode -eq 204) "HTTP $($logoutResp.StatusCode)"

$revokedCode = 0
try {
    Invoke-WebRequest -Method Get -Uri "$baseUrl/api/auth/me" -Headers @{ Authorization = "Bearer $token" } -UseBasicParsing | Out-Null
    $revokedCode = 200
} catch {
    if ($_.Exception.Response) { $revokedCode = [int]$_.Exception.Response.StatusCode }
}
Add-Check 'Revoked JWT Rejected' ($revokedCode -eq 401) "HTTP $revokedCode"

$failed = @($results | Where-Object { -not $_.Passed }).Count
if ($failed -gt 0) {
    throw "$failed TV1 Lite verification check(s) failed."
}
Write-Host "`nAll $($results.Count) TV1 Lite verification checks PASSED."

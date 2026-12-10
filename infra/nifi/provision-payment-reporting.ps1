[CmdletBinding()]
param(
    [string]$BaseUrl = "https://localhost:8443/nifi-api",
    [string]$Schedule = "3 mins"
)

$ErrorActionPreference = "Stop"
$nifiDirectory = Split-Path -Parent $MyInvocation.MyCommand.Path
$envFile = Join-Path $nifiDirectory ".env"

function Read-DotEnvValue {
    param([string]$Path, [string]$Name)

    $line = Get-Content -LiteralPath $Path |
        Where-Object { $_ -match ("^" + [regex]::Escape($Name) + "=") } |
        Select-Object -Last 1
    if (-not $line) {
        throw "Missing $Name in $Path."
    }
    return $line.Substring($Name.Length + 1)
}

if (-not (Test-Path -LiteralPath $envFile)) {
    throw "Missing infra/nifi/.env."
}

$username = Read-DotEnvValue -Path $envFile -Name "NIFI_USERNAME"
$password = Read-DotEnvValue -Path $envFile -Name "NIFI_PASSWORD"

function Invoke-NifiApi {
    param(
        [ValidateSet("GET", "POST", "PUT", "DELETE")]
        [string]$Method,
        [string]$Path,
        $Body = $null
    )

    $arguments = @(
        "-ksS",
        "--connect-timeout", "180",
        "--max-time", "180",
        "--fail-with-body",
        "-X", $Method,
        ($BaseUrl.TrimEnd("/") + $Path),
        "-H", "Authorization: Bearer $script:token",
        "-H", "Content-Type: application/json"
    )
    if ($null -ne $Body) {
        $json = $Body | ConvertTo-Json -Depth 40 -Compress
        $content = $json | & curl.exe @arguments --data-binary '@-'
    } else {
        $content = & curl.exe @arguments
    }
    if ($LASTEXITCODE -ne 0) {
        throw "NiFi API $Method $Path failed: $content"
    }
    if ([string]::IsNullOrWhiteSpace($content)) {
        return $null
    }
    return $content | ConvertFrom-Json
}

$script:token = & curl.exe -ksS --connect-timeout 180 --max-time 180 --fail-with-body -X POST `
    ($BaseUrl.TrimEnd("/") + "/access/token") `
    -H "Content-Type: application/x-www-form-urlencoded" `
    --data-urlencode "username=$username" `
    --data-urlencode "password=$password"
if ($LASTEXITCODE -ne 0 -or [string]::IsNullOrWhiteSpace($script:token)) {
    throw "Cannot authenticate to NiFi using infra/nifi/.env."
}

function Get-GroupFlow {
    param([string]$GroupId)
    return Invoke-NifiApi -Method GET -Path "/flow/process-groups/$GroupId"
}

function Get-ControllerServices {
    param([string]$GroupId)
    $result = Invoke-NifiApi -Method GET -Path (
        "/flow/process-groups/$GroupId/controller-services" +
        "?includeAncestorGroups=false&includeDescendantGroups=false"
    )
    return @($result.controllerServices)
}

function Ensure-ControllerService {
    param(
        [string]$GroupId,
        [string]$Name,
        [string]$Type,
        [string]$Artifact,
        [hashtable]$Properties = @{}
    )

    $existing = Get-ControllerServices -GroupId $GroupId |
        Where-Object { $_.component.name -eq $Name } |
        Select-Object -First 1
    if ($existing) {
        return $existing
    }

    return Invoke-NifiApi -Method POST -Path "/process-groups/$GroupId/controller-services" -Body @{
        revision = @{ version = 0 }
        component = @{
            name = $Name
            type = $Type
            bundle = @{
                group = "org.apache.nifi"
                artifact = $Artifact
                version = "2.4.0"
            }
            properties = $Properties
        }
    }
}

function Enable-ControllerService {
    param($Service)

    $current = Invoke-NifiApi -Method GET -Path "/controller-services/$($Service.id)"
    if ($current.component.state -eq "ENABLED") {
        return $current
    }
    return Invoke-NifiApi -Method PUT -Path "/controller-services/$($Service.id)/run-status" -Body @{
        revision = @{ version = $current.revision.version }
        state = "ENABLED"
        disconnectedNodeAcknowledged = $false
    }
}

function Ensure-Processor {
    param(
        [string]$GroupId,
        [string]$Name,
        [string]$Type,
        [hashtable]$Position,
        [hashtable]$Properties,
        [string[]]$AutoTerminatedRelationships = @(),
        [string]$SchedulingPeriod = "0 sec"
    )

    $flow = Get-GroupFlow -GroupId $GroupId
    $existing = @($flow.processGroupFlow.flow.processors) |
        Where-Object { $_.component.name -eq $Name } |
        Select-Object -First 1
    if ($existing) {
        $current = Invoke-NifiApi -Method GET -Path "/processors/$($existing.id)"
        if ($current.component.state -eq "RUNNING") {
            Invoke-NifiApi -Method PUT -Path "/processors/$($existing.id)/run-status" -Body @{
                revision = @{ version = $current.revision.version }
                state = "STOPPED"
                disconnectedNodeAcknowledged = $false
            } | Out-Null

            for ($attempt = 0; $attempt -lt 60; $attempt++) {
                Start-Sleep -Milliseconds 500
                $current = Invoke-NifiApi -Method GET -Path "/processors/$($existing.id)"
                if ($current.component.state -eq "STOPPED") {
                    break
                }
            }
            if ($current.component.state -ne "STOPPED") {
                throw "Processor $Name did not stop for configuration update."
            }
        }
        return Invoke-NifiApi -Method PUT -Path "/processors/$($existing.id)" -Body @{
            revision = @{ version = $current.revision.version }
            component = @{
                id = $existing.id
                name = $Name
                position = $Position
                config = @{
                    properties = $Properties
                    schedulingStrategy = "TIMER_DRIVEN"
                    schedulingPeriod = $SchedulingPeriod
                    concurrentlySchedulableTaskCount = 1
                    executionNode = "ALL"
                    penaltyDuration = "3 min"
                    yieldDuration = "3 min"
                    bulletinLevel = "WARN"
                    autoTerminatedRelationships = $AutoTerminatedRelationships
                }
            }
        }
    }

    return Invoke-NifiApi -Method POST -Path "/process-groups/$GroupId/processors" -Body @{
        revision = @{ version = 0 }
        component = @{
            name = $Name
            type = $Type
            bundle = @{
                group = "org.apache.nifi"
                artifact = "nifi-standard-nar"
                version = "2.4.0"
            }
            position = $Position
            config = @{
                properties = $Properties
                schedulingStrategy = "TIMER_DRIVEN"
                schedulingPeriod = $SchedulingPeriod
                concurrentlySchedulableTaskCount = 1
                executionNode = "ALL"
                penaltyDuration = "3 min"
                yieldDuration = "3 min"
                bulletinLevel = "WARN"
                autoTerminatedRelationships = $AutoTerminatedRelationships
            }
        }
    }
}

function Ensure-Connection {
    param(
        [string]$GroupId,
        [string]$Name,
        $Source,
        $Destination,
        [string[]]$Relationships
    )

    $flow = Get-GroupFlow -GroupId $GroupId
    $existing = @($flow.processGroupFlow.flow.connections) |
        Where-Object { $_.component.name -eq $Name } |
        Select-Object -First 1
    if ($existing) {
        return $existing
    }

    return Invoke-NifiApi -Method POST -Path "/process-groups/$GroupId/connections" -Body @{
        revision = @{ version = 0 }
        component = @{
            name = $Name
            source = @{
                id = $Source.id
                groupId = $GroupId
                type = "PROCESSOR"
            }
            destination = @{
                id = $Destination.id
                groupId = $GroupId
                type = "PROCESSOR"
            }
            selectedRelationships = $Relationships
            flowFileExpiration = "0 sec"
            backPressureObjectThreshold = 10000
            backPressureDataSizeThreshold = "512 MB"
            loadBalanceStrategy = "DO_NOT_LOAD_BALANCE"
            bends = @()
            prioritizers = @()
        }
    }
}

function Start-Processor {
    param($Processor)

    $current = $null
    for ($attempt = 0; $attempt -lt 10; $attempt++) {
        $current = Invoke-NifiApi -Method GET -Path "/processors/$($Processor.id)"
        if ($current.component.validationStatus -ne "VALIDATING") {
            break
        }
        Start-Sleep -Milliseconds 500
    }
    if ($current.component.state -eq "RUNNING") {
        return $current
    }
    if ($current.component.validationStatus -eq "INVALID") {
        throw "Processor $($current.component.name) is invalid: $($current.component.validationErrors -join '; ')"
    }
    return Invoke-NifiApi -Method PUT -Path "/processors/$($Processor.id)/run-status" -Body @{
        revision = @{ version = $current.revision.version }
        state = "RUNNING"
        disconnectedNodeAcknowledged = $false
    }
}

$rootFlow = Invoke-NifiApi -Method GET -Path "/flow/process-groups/root"
$rootId = $rootFlow.processGroupFlow.id
$rootGroups = @($rootFlow.processGroupFlow.flow.processGroups)
$paymentGroup = $rootGroups |
    Where-Object { $_.component.name -eq "ScentStation-ETL-Sync" } |
    Select-Object -First 1
if (-not $paymentGroup) {
    $paymentGroup = $rootGroups |
        Where-Object { $_.component.name -eq "ScentStation-Payment-Reporting" } |
        Select-Object -First 1
}

if (-not $paymentGroup) {
    $paymentGroup = Invoke-NifiApi -Method POST -Path "/process-groups/$rootId/process-groups" -Body @{
        revision = @{ version = 0 }
        component = @{
            name = "ScentStation-ETL-Sync"
            comments = "Incremental Payment -> Apache NiFi -> Reporting transactions"
            position = @{ x = 120; y = 120 }
        }
    }
}
$groupId = $paymentGroup.id

$orderDb = Ensure-ControllerService -GroupId $groupId -Name "OrderDBConnectionPool" `
    -Type "org.apache.nifi.dbcp.DBCPConnectionPool" -Artifact "nifi-dbcp-service-nar" -Properties @{
        "Database Connection URL" = '${NIFI_ORDER_DB_URL}'
        "Database Driver Class Name" = "com.mysql.cj.jdbc.Driver"
        "database-driver-locations" = "/opt/nifi/nifi-current/lib/mysql-connector-j.jar"
        "Database User" = '${NIFI_ORDER_DB_USERNAME}'
        "Password" = '${NIFI_ORDER_DB_PASSWORD}'
        "Validation-query" = "SELECT 1"
        "Max Total Connections" = "4"
        "dbcp-max-idle-conns" = "2"
    }
$reportingDb = Ensure-ControllerService -GroupId $groupId -Name "ReportingDBConnectionPool" `
    -Type "org.apache.nifi.dbcp.DBCPConnectionPool" -Artifact "nifi-dbcp-service-nar" -Properties @{
        "Database Connection URL" = '${NIFI_REPORTING_DB_URL}'
        "Database Driver Class Name" = "com.mysql.cj.jdbc.Driver"
        "database-driver-locations" = "/opt/nifi/nifi-current/lib/mysql-connector-j.jar"
        "Database User" = '${NIFI_REPORTING_DB_USERNAME}'
        "Password" = '${NIFI_REPORTING_DB_PASSWORD}'
        "Validation-query" = "SELECT 1"
        "Max Total Connections" = "4"
        "dbcp-max-idle-conns" = "2"
    }
$dialect = Ensure-ControllerService -GroupId $groupId -Name "MySQLDialect" `
    -Type "org.apache.nifi.database.dialect.service.StandardDatabaseDialectService" `
    -Artifact "nifi-database-dialect-service-nar"
$writer = Ensure-ControllerService -GroupId $groupId -Name "PaymentAvroWriter" `
    -Type "org.apache.nifi.avro.AvroRecordSetWriter" `
    -Artifact "nifi-record-serialization-services-nar"
$reader = Ensure-ControllerService -GroupId $groupId -Name "PaymentAvroReader" `
    -Type "org.apache.nifi.avro.AvroReader" `
    -Artifact "nifi-record-serialization-services-nar"

foreach ($service in @($orderDb, $reportingDb, $dialect, $writer, $reader)) {
    Enable-ControllerService -Service $service | Out-Null
}

$paymentSql = @'
SELECT
    p.reference AS reference,
    CAST(p.order_id AS CHAR) AS order_id,
    CASE
        WHEN o.tenant_id REGEXP '^[0-9]+$' THEN CAST(o.tenant_id AS UNSIGNED)
        ELSE NULL
    END AS tenant_id,
    CASE
        WHEN o.machine_id REGEXP '^[0-9]+$' THEN CAST(o.machine_id AS UNSIGNED)
        ELSE NULL
    END AS machine_id,
    CASE
        WHEN o.slot_id REGEXP '^[0-9]+$' THEN CAST(o.slot_id AS UNSIGNED)
        ELSE NULL
    END AS slot_id,
    MIN(oi.product_id) AS product_id,
    CAST(p.amount AS DECIMAL(15, 2)) AS amount,
    UPPER(TRIM(p.currency)) AS currency,
    UPPER(TRIM(p.status)) AS status,
    p.created_at AS created_at,
    p.paid_at AS paid_at,
    p.updated_at AS updated_at,
    CONCAT(DATE_FORMAT(p.updated_at, '%Y%m%d%H%i%s%f'), '|', p.reference) AS updated_at_watermark
FROM payments p
JOIN orders o ON o.id = p.order_id
LEFT JOIN order_items oi ON oi.order_id = o.id
GROUP BY
    p.reference,
    p.order_id,
    o.tenant_id,
    o.machine_id,
    o.slot_id,
    p.amount,
    p.currency,
    p.status,
    p.created_at,
    p.paid_at,
    p.updated_at
'@

$extract = Ensure-Processor -GroupId $groupId -Name "Extract-Incremental-Payment-Data" `
    -Type "org.apache.nifi.processors.standard.QueryDatabaseTableRecord" `
    -Position @{ x = 0; y = 0 } -SchedulingPeriod $Schedule -Properties @{
        "Database Connection Pooling Service" = $orderDb.id
        "db-fetch-db-type" = "MySQL"
        "Table Name" = "payment_order_item_projection"
        "db-fetch-sql-query" = $paymentSql
        "qdbtr-record-writer" = $writer.id
        "Maximum-value Columns" = "updated_at_watermark"
        "initial-load-strategy" = "Start at Beginning"
        "Fetch Size" = "500"
        "qdbt-max-rows" = "500"
        "qdbt-output-batch-size" = "1"
    }
$load = Ensure-Processor -GroupId $groupId -Name "Load-Transaction-Data" `
    -Type "org.apache.nifi.processors.standard.PutDatabaseRecord" `
    -Position @{ x = 500; y = 0 } -AutoTerminatedRelationships @("success") -Properties @{
        "put-db-record-record-reader" = $reader.id
        "db-type" = "MySQL"
        "put-db-record-statement-type" = "UPSERT"
        "put-db-record-dcbp-service" = $reportingDb.id
        "put-db-record-table-name" = "transactions"
        "put-db-record-translate-field-names" = "false"
        "put-db-record-unmatched-field-behavior" = "Ignore Unmatched Fields"
        "put-db-record-unmatched-column-behavior" = "Ignore Unmatched Columns"
        "put-db-record-update-keys" = "reference"
        "rollback-on-failure" = "true"
        "put-db-record-max-batch-size" = "500"
    }
$errors = Ensure-Processor -GroupId $groupId -Name "Save-ETL-Errors" `
    -Type "org.apache.nifi.processors.standard.PutFile" `
    -Position @{ x = 500; y = 350 } -AutoTerminatedRelationships @("success", "failure") -Properties @{
        "Directory" = "/opt/nifi/nifi-current/state/payment-reporting-errors"
        "Conflict Resolution Strategy" = "replace"
        "Create Missing Directories" = "true"
    }

Ensure-Connection -GroupId $groupId -Name "payment-records" `
    -Source $extract -Destination $load -Relationships @("success") | Out-Null
Ensure-Connection -GroupId $groupId -Name "load-errors" `
    -Source $load -Destination $errors -Relationships @("failure", "retry") | Out-Null

foreach ($processor in @($errors, $load, $extract)) {
    Start-Processor -Processor $processor | Out-Null
}

$finalFlow = Get-GroupFlow -GroupId $groupId
$processors = @($finalFlow.processGroupFlow.flow.processors)
$invalid = $processors | Where-Object { $_.component.validationStatus -eq "INVALID" }
if ($invalid) {
    throw "NiFi flow contains invalid processors: $($invalid.component.name -join ', ')"
}

Write-Host "Provisioned NiFi Payment -> Reporting in $($paymentGroup.component.name): $($processors.Count) processors, polling schedule $Schedule."
Write-Host "The flow uses a payments.updated_at/reference watermark and UPSERT by reference; nifi-conf-backup is not used."

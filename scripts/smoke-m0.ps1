param([string]$BaseUrl = 'http://127.0.0.1:8080', [string]$WebUrl = 'http://127.0.0.1:5173', [switch]$RestartChecks)
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

function Assert-That([bool]$Condition, [string]$Message) {
    if (-not $Condition) { throw $Message }
    Write-Output "PASS: $Message"
}
function Wait-Healthy {
    $deadline = (Get-Date).AddSeconds(180)
    do {
        try {
            $health = Invoke-RestMethod "$BaseUrl/actuator/health" -TimeoutSec 10
            if ($health.status -eq 'UP') { return }
        } catch { }
        Start-Sleep -Seconds 2
    } while ((Get-Date) -lt $deadline)
    throw 'Platform did not become healthy within 180 seconds.'
}
function Expect-Status([string]$Url, [int]$Expected) {
    $actual = 0
    try { $actual = [int](Invoke-WebRequest $Url -TimeoutSec 20).StatusCode }
    catch {
        if ($null -eq $_.Exception.Response) { throw }
        $actual = [int]$_.Exception.Response.StatusCode
    }
    Assert-That ($actual -eq $Expected) "HTTP $Expected for $Url"
}
function Read-Context {
    Invoke-RestMethod "$BaseUrl/api/projects/foundation/snapshots/foundation-v1/context/useResource" -TimeoutSec 20
}

Wait-Healthy
$context = Read-Context
Assert-That ($context.prerequisites.Count -eq 1) 'Neo4j returns exactly one prerequisite path'
Assert-That ($context.prerequisites[0].nodes[1].id -eq 'prepareResource') 'Prerequisite is prepareResource'
Assert-That ($context.rules[0].nodes[0].id -eq 'resource-exists') 'Requirement is retrieved from Neo4j'
Assert-That ($context.producers[0].nodes[2].id -eq 'prepareResource') 'Value producer is retrieved'
Assert-That ($context.'db-checks'[0].nodes[2].id -eq 'resource-by-id') 'Associated named DB mapping is retrieved'
Assert-That ($context.rules[0].nodes[0].sourceRefs[0] -match '@[a-f0-9]{64}$') 'Retrieved requirement retains immutable source evidence'
$source = Invoke-RestMethod "$BaseUrl/api/projects/foundation/documents/foundation-document-v1" -TimeoutSec 10
Assert-That ($source.body -match 'resource-exists') 'Original source text is inspectable'
$snapshots = (Invoke-RestMethod "$BaseUrl/api/foundation" -TimeoutSec 10).snapshots
$foundation = $snapshots | Where-Object { $_.id -eq 'foundation-v1' }
Assert-That ($foundation.import_status -eq 'READY' -and $foundation.node_count -eq 6 -and $foundation.edge_count -eq 6) 'Projection is READY with validated counts'
$web = Invoke-WebRequest $WebUrl -TimeoutSec 10
Assert-That ($web.StatusCode -eq 200 -and $web.Content -match 'TestWeaver') 'Frontend HTML is served'
$proxy = Invoke-RestMethod "$WebUrl/actuator/health" -TimeoutSec 10
Assert-That ($proxy.status -eq 'UP') 'Frontend proxy reaches backend health'
Expect-Status "$BaseUrl/api/projects/other-project/snapshots/foundation-v1/context/useResource" 404
Expect-Status "$BaseUrl/api/projects/foundation/snapshots/other-snapshot/context/useResource" 404
Expect-Status "$BaseUrl/api/projects/foundation/snapshots/foundation-v1/context/unknownOperation" 404

$retrievalId = [guid]$context.retrievalId
$stored = docker compose exec -T platform-db psql -U testweaver -d testweaver -tAc "SELECT count(*) FROM context_retrieval WHERE id='$retrievalId'"
if ($LASTEXITCODE -ne 0) { throw 'Could not inspect stored retrieval' }
Assert-That ($stored.Trim() -eq '1') 'Retrieval evidence is actually persisted in PostgreSQL'

if ($RestartChecks) {
    try {
        docker compose stop neo4j
        if ($LASTEXITCODE -ne 0) { throw 'Neo4j stop failed' }
        Expect-Status "$BaseUrl/api/projects/foundation/snapshots/foundation-v1/context/useResource" 503
        Expect-Status "$BaseUrl/actuator/health" 503
    } finally {
        docker compose start neo4j
        if ($LASTEXITCODE -ne 0) { throw 'Neo4j restart failed' }
    }
    Wait-Healthy
    $afterRestart = Read-Context
    Assert-That ($afterRestart.prerequisites[0].edges[0].id -eq $context.prerequisites[0].edges[0].id) 'Graph survives Neo4j restart before reimport'
    docker compose restart platform
    if ($LASTEXITCODE -ne 0) { throw 'Platform restart failed' }
    Wait-Healthy
    $afterImport = Read-Context
    Assert-That ($afterImport.prerequisites.Count -eq 1) 'Repeated import does not duplicate dependencies'
    $snapshots = (Invoke-RestMethod "$BaseUrl/api/foundation" -TimeoutSec 10).snapshots
    $foundation = $snapshots | Where-Object { $_.id -eq 'foundation-v1' }
    Assert-That ($foundation.node_count -eq 6 -and $foundation.edge_count -eq 6) 'Repeated import preserves exact graph counts'
}
Write-Output 'Milestone 0 smoke checks completed. No business tests were executed.'

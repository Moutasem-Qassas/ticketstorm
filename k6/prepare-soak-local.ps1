# Prepares a local capacity or soak test: starts the app with the soak profile,
# waits until every soak event has reached inventory, and exports data/events.json.
#
#   .\prepare-soak-local.ps1 -Events 10
#
# The soak events are created by the app on startup (SoakTestCatalogSeeder); their
# inventory seats are created asynchronously by EventPublishedListener, so "app is
# healthy" does not mean "seats exist". This script waits for both, and fails if an
# EventPublished publication stays incomplete (a failed listener, not a slow one).
param(
    [int]$Events = 10,
    [ValidateSet('pessimistic', 'optimistic', 'conditional')][string]$Mode = 'conditional',
    [int]$PoolSize = 10,
    [int]$TimeoutSeconds = 300
)

$ErrorActionPreference = 'Stop'
$seatsPerEvent = 500

Push-Location (Join-Path $PSScriptRoot '..\docker')
try {
    function Invoke-Sql([string]$Sql) {
        $Sql | docker compose exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -At'
    }

    Write-Host "== Starting app: profiles local,soak, $Events soak events, mode=$Mode, pool=$PoolSize"
    $env:SPRING_PROFILES_ACTIVE = 'local,soak'
    $env:SOAK_EVENTS = $Events
    $env:LOCKING_MODE = $Mode
    $env:POOL_SIZE = $PoolSize
    docker compose --profile app up -d --force-recreate app | Out-Null

    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    do {
        if ((Get-Date) -gt $deadline) { throw "App not healthy after $TimeoutSeconds s" }
        Start-Sleep -Seconds 2
        $health = docker inspect --format '{{.State.Health.Status}}' ticketstorm-app-1
    } until ($health -eq 'healthy')

    # catalog events | events with inventory seats | inventory seats | incomplete EventPublished publications
    $progressSql = @"
SELECT (SELECT count(*) FROM cat_events WHERE name LIKE 'Soak Event %'),
       (SELECT count(DISTINCT s.event_id) FROM inv_seats s JOIN cat_events e ON e.id = s.event_id WHERE e.name LIKE 'Soak Event %'),
       (SELECT count(*) FROM inv_seats s JOIN cat_events e ON e.id = s.event_id WHERE e.name LIKE 'Soak Event %'),
       (SELECT count(*) FROM event_publication WHERE event_type LIKE '%EventPublished' AND completion_date IS NULL);
"@
    do {
        if ((Get-Date) -gt $deadline) {
            throw "Inventory not ready after $TimeoutSeconds s (catalog|with seats|seats|incomplete = $progress). Check the app logs."
        }
        Start-Sleep -Seconds 2
        $progress = Invoke-Sql $progressSql
        $catalog, $withSeats, $seats, $incomplete = ($progress -split '\|') | ForEach-Object { [int]$_ }
        Write-Host "   catalog $catalog, with seats $withSeats, seats $seats, incomplete publications $incomplete"
    } until ($catalog -ge $Events -and $withSeats -eq $catalog -and $seats -eq $catalog * $seatsPerEvent -and $incomplete -eq 0)

    $out = Join-Path $PSScriptRoot 'data\events.json'
    Get-Content (Join-Path $PSScriptRoot 'sql\export-events.sql') |
        docker compose exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -At' |
        Set-Content $out
    $exported = (Get-Content $out -Raw | ConvertFrom-Json).Count
    if ($exported -ne $catalog) { throw "Exported $exported events, expected $catalog" }

    Write-Host "== Ready: $exported soak events ($($exported * $seatsPerEvent) seats) in data\events.json"
}
finally {
    Remove-Item Env:SPRING_PROFILES_ACTIVE, Env:SOAK_EVENTS, Env:LOCKING_MODE, Env:POOL_SIZE -ErrorAction SilentlyContinue
    Pop-Location
}

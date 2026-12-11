param(
    [Parameter(Mandatory)][ValidateSet('pessimistic', 'optimistic')][string]$Mode,
    [Parameter(Mandatory)][string]$EventId,
    [int]$Buyers = 1000,
    [int]$Warmups = 3,
    [int]$Runs = 5,
    [int]$CooldownSeconds = 60
)

Push-Location (Join-Path $PSScriptRoot '..\docker')
try {
$raw = Join-Path $PSScriptRoot 'results\raw'
New-Item -ItemType Directory -Force $raw | Out-Null

function Invoke-Psql([string]$File) {
    Get-Content (Join-Path $PSScriptRoot "sql\$File") |
        docker compose exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
}

# Same starting point for both strategies: a freshly started (cold) app.
Write-Host "== Recreating app in $Mode mode"
$env:LOCKING_MODE = $Mode
docker compose up -d --force-recreate app | Out-Null
do {
    Start-Sleep -Seconds 2
    $health = docker inspect --format '{{.State.Health.Status}}' ticketstorm-app-1
} until ($health -eq 'healthy')

$total = $Warmups + $Runs
for ($i = 1; $i -le $total; $i++) {
    $isWarmup = $i -le $Warmups
    $label = if ($isWarmup) { "warmup$i" } else { "run$($i - $Warmups)" }
    $name = "$Mode-$Buyers-$label"
    $report = "/results/raw/$name.html"
    $log = Join-Path $raw "$name.txt"

    Write-Host "== $name"
    Invoke-Psql 'reset.sql' | Out-Null
    docker compose exec redis-holds redis-cli FLUSHDB | Out-Null

    docker compose --profile app --profile load run --rm `
        -e EVENT_ID=$EventId -e BUYERS=$Buyers `
        -e K6_WEB_DASHBOARD_PERIOD=1s -e "K6_WEB_DASHBOARD_EXPORT=$report" `
        k6 run /scripts/spike.js | Tee-Object -FilePath $log

    Invoke-Psql 'verify.sql' | Tee-Object -FilePath $log -Append

    if ($i -lt $total) { Start-Sleep -Seconds $CooldownSeconds }
}
Write-Host "== Done. Logs in $raw"
} finally {
    Pop-Location
}
param(
    [Parameter(Mandatory)][ValidateSet('pessimistic', 'optimistic', 'conditional')][string]$Mode,
    [Parameter(Mandatory)][string]$EventId,
    [int]$Buyers = 1000,
    [int]$PoolSize = 10,
    [int]$Warmups = 3,
    [int]$Runs = 5,
    [int]$CooldownSeconds = 60
)

Push-Location (Join-Path $PSScriptRoot '..\docker')
try {
    # Every series gets its own folder, so earlier logs are never overwritten.
    $series = "$(Get-Date -Format 'yyyyMMdd-HHmm')-$Mode-pool$PoolSize-$Buyers"
    $raw = Join-Path $PSScriptRoot "results\raw\$series"
    New-Item -ItemType Directory -Force $raw | Out-Null

    function Invoke-Psql([string]$File) {
        Get-Content (Join-Path $PSScriptRoot "sql\$File") |
            docker compose exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"'
    }

    # Record what produced these numbers.
    @(
        "series:   $series"
        "date:     $(Get-Date -Format o)"
        "commit:   $(git rev-parse HEAD)"
        "mode:     $Mode"
        "pool:     $PoolSize"
        "buyers:   $Buyers"
        "warmups:  $Warmups"
        "runs:     $Runs"
        "cooldown: $CooldownSeconds s"
    ) | Set-Content (Join-Path $raw 'metadata.txt')

    # Same starting point for every series: a freshly started (cold) app.
    Write-Host "== Recreating app: mode=$Mode pool=$PoolSize"
    $env:LOCKING_MODE = $Mode
    $env:POOL_SIZE = $PoolSize
    docker compose up -d --force-recreate app | Out-Null
    do {
        Start-Sleep -Seconds 2
        $health = docker inspect --format '{{.State.Health.Status}}' ticketstorm-app-1
    } until ($health -eq 'healthy')

    # Fail fast if the app is not running with the requested pool size.
    $maxLine = curl.exe -s http://localhost:8080/actuator/prometheus | Select-String 'hikaricp_connections_max\{'
    $actualPool = [int][double](($maxLine.ToString() -split ' ')[-1])
    if ($actualPool -ne $PoolSize) {
        throw "App reports a pool of $actualPool connections, expected $PoolSize"
    }
    Write-Host "== Pool size confirmed: $actualPool"

    $total = $Warmups + $Runs
    for ($i = 1; $i -le $total; $i++) {
        $isWarmup = $i -le $Warmups
        $label = if ($isWarmup) { "warmup$i" } else { "run$($i - $Warmups)" }
        $report = "/results/raw/$series/$label.html"
        $log = Join-Path $raw "$label.txt"

        Write-Host "== $series $label"
        Invoke-Psql 'reset.sql' | Out-Null
        docker compose exec redis-holds redis-cli FLUSHDB | Out-Null

        docker compose --profile app --profile load run --rm `
            -e EVENT_ID=$EventId -e BUYERS=$Buyers `
            -e K6_WEB_DASHBOARD_PERIOD=1s -e "K6_WEB_DASHBOARD_EXPORT=$report" `
            k6 run /scripts/spike.js | Tee-Object -FilePath $log

        $verify = Invoke-Psql 'verify.sql'
        $verify | Tee-Object -FilePath $log -Append

        # A run that oversold is never a data point: stop the series.
        $row = $verify | Where-Object { $_ -match '^\s*\d+\s*\|\s*\d+\s*\|\s*\d+\s*$' } | Select-Object -First 1
        $oversold = [int](($row -split '\|')[2].Trim())
        if ($oversold -ne 0) {
            throw "Oversold seats detected ($oversold) in $label; series aborted"
        }

        if ($i -lt $total) { Start-Sleep -Seconds $CooldownSeconds }
    }
    Write-Host "== Done. Logs in $raw"
} finally {
    Pop-Location
}

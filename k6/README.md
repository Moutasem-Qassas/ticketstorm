# Load tests

k6 scripts for the flash-sale spike test (NFR-1, NFR-2, NFR-3). k6 runs as a Compose service against the `app` container, so nothing needs to be installed locally.

## What the spike test does

`spike.js` starts N buyers at once (`per-vu-iterations`, one iteration each). Each buyer tries up to three random seats: claim a hold, then confirm the sale. A `409` is the normal outcome of a flash sale, so it is not counted as a failed request.

Custom counters: `holds_claimed`, `holds_rejected`, `sales_confirmed`, `sales_rejected`, `unexpected_responses`.

Thresholds: hold and sale p95 < 500 ms and p99 < 1 s; zero unexpected responses.

## Correctness check

k6 only sees responses, so zero oversells is proven in SQL after every run (`sql/verify.sql`):

- `oversold_seats` must be 0
- `sold_seats` = `sold_allocations` = k6 `sales_confirmed`

## Running a series

From this folder, with the infrastructure running (`docker compose up -d` in `docker/`):

```powershell
# Once per fresh database: export the demo event's seat IDs and read its event ID
New-Item -ItemType Directory -Force .\data, .\results | Out-Null
"SELECT json_agg(seat_id) FROM inv_seats;" | docker compose -f ..\docker\compose.yaml exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -At' | Set-Content .\data\seats.json
$eventId = "SELECT DISTINCT event_id FROM inv_seats;" | docker compose -f ..\docker\compose.yaml exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -At'

# One series per locking strategy
.\run-series-local.ps1 -Mode pessimistic -EventId $eventId
.\run-series-local.ps1 -Mode optimistic  -EventId $eventId
```

`run-series-local.ps1` recreates the app in the requested mode and pool size (`-PoolSize`, default 10) with a cold JVM, checks the app really runs with that pool size, runs 3 warm-up runs that are discarded, then 5 measured runs with a 60-second cooldown between runs. Before every run it resets seats and allocations (`sql/reset.sql`) and flushes the holds Redis; after every run it verifies correctness and aborts the series if any seat was oversold. Each series writes its logs, HTML reports and a `metadata.txt` (commit, mode, pool size, buyers) to its own timestamped folder under `results/raw/`, which is not committed.

The web dashboard skips its HTML report when a run is very short, so some runs have a log but no report. The logs are the source of truth; result documents summarise them.

## Methodology

Every series follows the same procedure, so results are comparable:

- The app is recreated before each series (cold JVM), followed by warm-up runs that are discarded.
- Seats, allocations and holds are reset before every run, and `sql/verify.sql` runs after it.
- Results report the median and the range of the measured runs.
- Only the services the test needs are running.

Each result document records its own hardware, configuration, run conditions and limitations.

## Results

Published results live in `results/`. Exploratory runs, useful for decisions but too noisy to publish, live in `results/exploratory/`.

- Exploratory: [locking strategies, 1,000 buyers, laptop (2026-12-10)](results/exploratory/2026-12-10-laptop-locking-1000.md)
- Exploratory: [effect of the sold-seat marker, 1,000 buyers, laptop (2026-12-15)](results/exploratory/2026-12-15-laptop-sold-marker-1000.md)
- Exploratory: [connection pool size 10/20/40, 1,000 buyers, laptop (2026-12-15)](results/exploratory/2026-12-15-laptop-pool-size-1000.md)

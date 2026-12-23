# Load tests

k6 scripts for the flash-sale spike test (NFR-1, NFR-2, NFR-3). The same test runs in two places:

- **Locally**, for quick exploratory runs: k6 runs as a Compose service next to the `app` container, so nothing needs to be installed. k6 and the app share the machine, so latency is too noisy to publish.
- **In the cloud**, for published results: the app and k6 run on two separate VMs in the same private network, and every run is recorded together with what each resource was doing.

## What the spike test does

`spike.js` starts N buyers at once (`per-vu-iterations`, one iteration each). Each buyer tries up to three random seats: claim a hold, then confirm the sale. A `409` is the normal outcome of a flash sale, so it is not counted as a failed request.

Custom counters: `holds_claimed`, `holds_rejected`, `sales_confirmed`, `sales_rejected`, `unexpected_responses`.

Thresholds: hold and sale p95 < 500 ms and p99 < 1 s; zero unexpected responses.

## Correctness check

k6 only sees responses, so zero oversells is proven in SQL after every run (`sql/verify.sql`):

- `oversold_seats` must be 0
- `sold_seats` = `sold_allocations` = k6 `sales_confirmed`

## Running locally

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

## Running in the cloud

Two VMs in one private network: the app VM runs `postgres`, `redis-holds` and `app` from `docker/compose.yaml`; the load VM runs k6 and drives the app VM over SSH (`~/.ssh/to_app`). k6 reaches the app on its private IP. The load VM needs `data/seats.json`.

On the load VM:

```bash
./run-series-cloud.sh --mode conditional --event-id EVENT_ID
./ab-modes.sh EVENT_ID pessimistic conditional    # A, B, A, B
./ab-observability.sh EVENT_ID conditional        # module observation on/off, A, B, A, B
```

Options: `--buyers 1000`, `--pool 10`, `--warmups 15`, `--runs 5`, `--warmup-cooldown 5`, `--run-cooldown 60`, `--app-host 172.16.0.4`, `--tag NAME`.

Same procedure as the local runner, plus:

- 15 warm-ups, 5 s apart; every measured run follows the full cooldown.
- The series stops on any oversold seat, a run with no sales, or any unexpected response.
- Monitors record CPU (including steal) on both VMs, CPU per container, PostgreSQL sessions and lock waits, HikariCP pending and connection hold time, and JVM CPU, JIT and GC for every run, next to its k6 log.

## Capacity and soak tests

`capacity.js` and `soak.js` send buyers at a fixed rate (an open model) instead of all at once. Events are sold one after another, 1,000 buyers per 500-seat event, and 30% of buyers who get a hold walk away. The app seeds the events itself under the `soak` profile (`SOAK_EVENTS`); the runner checks before starting that they last the whole test.

On the load VM:

```bash
./run-steady-cloud.sh --test capacity --events 260            # 100 buyers/s, +100 every 30 s, 12 steps
./run-steady-cloud.sh --test soak --events 1300 --rate 700    # 30 minutes
```

- Fresh database and Redis for every test, a 3-minute warm-up, then the measured run from the first unused event.
- Latency per step (capacity) or per minute (soak) in the k6 summary.
- Monitors as above, plus heap after GC, Redis memory and keys, and table sizes, through the whole run.
- The soak keeps sampling for 6 minutes after the load stops, to watch abandoned holds expire.

Locally, `prepare-soak-local.ps1 -Events 10` starts the app with the soak profile and exports `data/events.json`.

## Methodology

Every series follows the same procedure, so results are comparable:

- The app is recreated before each series (cold JVM), followed by warm-up runs that are discarded (3 locally, 15 in the cloud).
- Seats, allocations and holds are reset before every run, and `sql/verify.sql` runs after it.
- Results report the median and the range of the measured runs.
- Only the services the test needs are running.
- One variable changes per comparison; comparisons in the cloud are interleaved A/B series in one session.

Each result document records its own hardware, configuration, run conditions and limitations.

## Results

Published results live in `results/`. Exploratory runs, useful for decisions but too noisy to publish, live in `results/exploratory/`.

- [Sale latency: locking strategy and observability, 1,000 buyers, Azure (2026-12-19)](results/2026-12-19-azure-sale-latency-1000.md): sale p95 471 ms, 0 oversold
- [Sustained load: capacity and a 30-minute soak, Azure (2026-12-21)](results/2026-12-21-azure-capacity-soak.md): at least 900 buyers/s with sale p95 27 ms; 30 min at 700 buyers/s with 0 oversold and no server-side degradation
- Exploratory: [locking strategies, 1,000 buyers, laptop (2026-12-10)](results/exploratory/2026-12-10-laptop-locking-1000.md)
- Exploratory: [effect of the sold-seat marker, 1,000 buyers, laptop (2026-12-15)](results/exploratory/2026-12-15-laptop-sold-marker-1000.md)
- Exploratory: [connection pool size 10/20/40, 1,000 buyers, laptop (2026-12-15)](results/exploratory/2026-12-15-laptop-pool-size-1000.md)

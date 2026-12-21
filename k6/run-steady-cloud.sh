#!/usr/bin/env bash
# Runs a capacity or soak test in the cloud. Runs on the load VM (k6 runs here)
# and drives the app VM over SSH on the private network, like run-series-cloud.sh.
#
#   ./run-steady-cloud.sh --test capacity --events 260
#   ./run-steady-cloud.sh --test soak --events 400 --rate 120
#
# Procedure:
#   1. Fresh database and Redis (docker compose down -v), so every test starts from the same state.
#   2. Start the app with the soak profile; it seeds --events soak events of 500 seats.
#      Wait until every event has its inventory seats and no EventPublished publication is pending.
#   3. VACUUM ANALYZE, then export data/events.json.
#   4. Warm-up: --warmup-rate buyers/s for --warmup-minutes (JIT), then --cooldown seconds.
#   5. The measured test, starting at the first event the warm-up did not use.
#   6. Soak only: keep sampling for --tail-minutes after the load stops, to see abandoned holds expire.
#   7. Verify: 0 oversold seats, 0 unexpected responses.
#
# Options (defaults): --mode conditional  --pool 10  --app-host 172.16.0.4  --tag NAME
#   --no-dashboard (no live k6 web dashboard or HTML report: less CPU on the load VM)
#   --warmup-rate 100  --warmup-minutes 3  --cooldown 60  --buyers-per-event 1000  --walk-away 0.3
#   capacity: --start-rate 100  --step 100  --steps 12  --step-seconds 30
#   soak:     --rate (required)  --duration 30 (minutes)  --tail-minutes 6
#
# Monitors, next to the k6 log in results/raw/SERIES/main/: everything run-series-cloud.sh records
# (CPU, containers, PostgreSQL sessions, HikariCP, JIT, GC) plus JVM heap every second,
# Redis memory and key count every 10 s and table sizes every minute (sql/tables.sql).
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APP_KEY="$HOME/.ssh/to_app"
K6_IMAGE="grafana/k6:2.4.0"
SEATS_PER_EVENT=500

TEST=""
EVENTS=""
MODE="conditional"
POOL=10
APP_HOST="172.16.0.4"
TAG=""
WARMUP_RATE=100
WARMUP_MINUTES=3
COOLDOWN=60
BUYERS_PER_EVENT=1000
WALK_AWAY=0.3
START_RATE=100
STEP=100
STEPS=12
STEP_SECONDS=30
RATE=""
DURATION=30
TAIL_MINUTES=6
DASHBOARD=true

log() { printf '[%s] %s\n' "$(date -u +%H:%M:%S)" "$*"; }
die() { log "ERROR: $*" >&2; exit 1; }

while [[ $# -gt 0 ]]; do
  case "$1" in
    --test) TEST="$2"; shift 2 ;;
    --events) EVENTS="$2"; shift 2 ;;
    --mode) MODE="$2"; shift 2 ;;
    --pool) POOL="$2"; shift 2 ;;
    --app-host) APP_HOST="$2"; shift 2 ;;
    --tag) TAG="$2"; shift 2 ;;
    --warmup-rate) WARMUP_RATE="$2"; shift 2 ;;
    --warmup-minutes) WARMUP_MINUTES="$2"; shift 2 ;;
    --cooldown) COOLDOWN="$2"; shift 2 ;;
    --buyers-per-event) BUYERS_PER_EVENT="$2"; shift 2 ;;
    --walk-away) WALK_AWAY="$2"; shift 2 ;;
    --start-rate) START_RATE="$2"; shift 2 ;;
    --step) STEP="$2"; shift 2 ;;
    --steps) STEPS="$2"; shift 2 ;;
    --step-seconds) STEP_SECONDS="$2"; shift 2 ;;
    --rate) RATE="$2"; shift 2 ;;
    --duration) DURATION="$2"; shift 2 ;;
    --tail-minutes) TAIL_MINUTES="$2"; shift 2 ;;
    --no-dashboard) DASHBOARD=false; shift ;;
    *) die "Unknown option: $1" ;;
  esac
done

[[ "$TEST" == "capacity" || "$TEST" == "soak" ]] || die "--test must be capacity or soak"
[[ "$MODE" == "pessimistic" || "$MODE" == "optimistic" || "$MODE" == "conditional" ]] ||
  die "--mode must be pessimistic, optimistic or conditional"
[[ -n "$EVENTS" ]] || die "--events is required"
[[ "$TEST" == "capacity" || -n "$RATE" ]] || die "--rate is required for a soak test"
[[ "$TEST" == "soak" ]] || TAIL_MINUTES=0

# Check before anything starts that the seeded events last the whole test.
ceil_div() { echo $(( ($1 + $2 - 1) / $2 )); }
WARMUP_BUYERS=$((WARMUP_RATE * WARMUP_MINUTES * 60))
WARMUP_EVENTS="$(ceil_div "$WARMUP_BUYERS" "$BUYERS_PER_EVENT")"
if [[ "$TEST" == "soak" ]]; then
  MAIN_BUYERS=$((RATE * DURATION * 60))
else
  MAIN_BUYERS=0
  for ((i = 0; i < STEPS; i++)); do MAIN_BUYERS=$((MAIN_BUYERS + (START_RATE + i * STEP) * STEP_SECONDS)); done
fi
NEEDED=$((WARMUP_EVENTS + $(ceil_div "$MAIN_BUYERS" "$BUYERS_PER_EVENT")))
[[ "$EVENTS" -ge "$NEEDED" ]] ||
  die "--events $EVENTS is too few: warm-up ($WARMUP_BUYERS buyers) + test ($MAIN_BUYERS buyers) need $NEEDED"
log "Buyers: warm-up $WARMUP_BUYERS ($WARMUP_EVENTS events), test $MAIN_BUYERS; events needed $NEEDED, seeding $EVENTS"

# Runs a command on the app VM, inside the repo's docker/ folder.
on_app() {
  ssh -i "$APP_KEY" -o BatchMode=yes -o ConnectTimeout=10 "azureuser@$APP_HOST" \
    "cd ~/ticketstorm/docker && $1"
}
# Feeds SQL on stdin to psql in the app VM's PostgreSQL container; -At gives bare values.
psql_app_stdin() {
  on_app "docker compose exec -T postgres sh -c 'psql -U \"\$POSTGRES_USER\" -d \"\$POSTGRES_DB\" -v ON_ERROR_STOP=1 $1'"
}
psql_app() { psql_app_stdin "" <"$SCRIPT_DIR/sql/$1"; }
psql_app_at() { psql_app_stdin "-At" <"$SCRIPT_DIR/sql/$1"; }
VM_SIZE_CMD="curl -fsS --max-time 5 -H Metadata:true 'http://169.254.169.254/metadata/instance/compute/vmSize?api-version=2021-02-01&format=text'"

wait_healthy() { # container, timeout in seconds
  local deadline=$((SECONDS + $2))
  until [[ "$(on_app "docker inspect --format '{{.State.Health.Status}}' $1" </dev/null || true)" == "healthy" ]]; do
    [[ "$SECONDS" -lt "$deadline" ]] || die "$1 not healthy within $2 s"
    sleep 5
  done
}

# Load VM side: whole-VM CPU, and from the app's metrics endpoint every second: connection pool,
# process CPU, JIT, GC, and heap (jvm_gc_live_data_size_bytes = old generation after the last
# major GC: the line to watch for a leak).
monitor_load_start() {
  local dir="$1"
  vmstat -t 1 >"$dir/load-vmstat.txt" 2>&1 &
  echo $! >"$dir/.vmstat.pid"
  (
    while [[ ! -f "$dir/.stop" ]]; do
      date -u +%H:%M:%S
      curl -fsS --max-time 1 "http://$APP_HOST:8080/actuator/prometheus" |
        grep -E '^(hikaricp_connections_(active|pending|(acquire|usage)_seconds_(count|sum|max))|process_cpu_usage|process_uptime_seconds|jvm_compilation_time_ms_total|jvm_gc_pause_seconds_(count|sum)|jvm_gc_live_data_size_bytes|jvm_gc_max_data_size_bytes|jvm_memory_used_bytes\{area="heap")' || true
      sleep 1
    done
  ) >"$dir/app-metrics.txt" 2>&1 &
}
# Long samplers for slow trends: Redis memory and keys every 10 s, table sizes every minute.
monitor_long_start() {
  local dir="$1"
  (
    echo "time used_memory_bytes keys"
    while :; do
      echo "$(date -u +%H:%M:%S) $(on_app "docker compose exec -T redis-holds sh -c 'redis-cli INFO memory | sed -n \"s/^used_memory:\\([0-9]*\\).*/\\1/p\"; redis-cli DBSIZE'" </dev/null | tr -d '\r' | tr '\n' ' ')"
      sleep 10
    done
  ) >"$dir/redis-samples.txt" 2>&1 &
  echo $! >"$dir/.redis.pid"
  (
    while :; do
      psql_app tables.sql || true
      sleep 60
    done
  ) >"$dir/pg-tables.txt" 2>&1 &
  echo $! >"$dir/.tables.pid"
}
monitor_load_stop() {
  touch "$1/.stop"
  kill "$(cat "$1/.vmstat.pid")" 2>/dev/null || true
  sleep 2
  rm -f "$1/.stop" "$1/.vmstat.pid"
}
monitor_long_stop() {
  # Take one last table sample, then stop both loops (the table loop sleeps 60 s, so waiting
  # for it to notice a stop file would take up to a minute).
  psql_app tables.sql >>"$1/pg-tables.txt" || true
  kill "$(cat "$1/.redis.pid")" "$(cat "$1/.tables.pid")" 2>/dev/null || true
  rm -f "$1/.redis.pid" "$1/.tables.pid"
}
snapshot() {
  on_app "docker compose exec -T redis-holds redis-cli INFO all" </dev/null >"$1/redis-info-$2.txt"
  psql_app stats.sql >"$1/pg-stats-$2.txt"
}

# One k6 run of capacity.js or soak.js; extra -e options come in as arguments.
run_k6() { # label script [-e NAME=value ...]
  local label="$1" script="$2"
  shift 2
  set +e
  docker run --rm --network host \
    -v "$SCRIPT_DIR":/scripts:ro -v "$RAW":/out -w /scripts \
    -e BASE_URL="http://$APP_HOST:8080/api/v1" -e BUYERS_PER_EVENT="$BUYERS_PER_EVENT" -e WALK_AWAY="$WALK_AWAY" \
    -e K6_WEB_DASHBOARD="$DASHBOARD" -e K6_WEB_DASHBOARD_PERIOD=10s -e K6_WEB_DASHBOARD_EXPORT="/out/$label.html" \
    "$@" "$K6_IMAGE" run --summary-mode=full "$script" 2>&1 | tee "$RAW/$label.txt"
  local k6_exit="${PIPESTATUS[0]}"
  set -e
  echo "k6 exit code: $k6_exit" >>"$RAW/$label.txt"

  # A run with no sales or with unexpected responses means the test itself is broken, not slow.
  local sold unexpected
  sold="$(awk '/^ *sales_confirmed\.\./ {print $2; exit}' "$RAW/$label.txt")"
  unexpected="$(awk '/^ *unexpected_responses\.\./ {print $2; exit}' "$RAW/$label.txt")"
  [[ "${sold:-0}" -gt 0 ]] || die "No sales confirmed in $label; check the app logs"
  [[ "${unexpected:-0}" -eq 0 ]] || die "$unexpected unexpected responses in $label"
}

on_app true </dev/null || die "Cannot reach the app VM at $APP_HOST over SSH"
scp -q -i "$APP_KEY" "$SCRIPT_DIR/monitor-app.sh" "azureuser@$APP_HOST:monitor-app.sh"

if [[ "$TEST" == "soak" ]]; then SHAPE="rate$RATE-${DURATION}m"; else SHAPE="from$START_RATE-step$STEP-x$STEPS"; fi
SERIES="$(date -u +%Y%m%d-%H%M)-cloud-$TEST-$MODE-pool$POOL-$SHAPE${TAG:+-$TAG}"
RAW="$SCRIPT_DIR/results/raw/$SERIES"
mkdir -p "$RAW/main"
chmod 777 "$RAW" # the k6 container runs as a different user and writes HTML reports here

{
  echo "series:     $SERIES"
  echo "date:       $(date -u +%Y-%m-%dT%H:%M:%SZ)"
  echo "commit:     $(on_app 'git rev-parse HEAD' </dev/null)"
  echo "uncommitted: $(on_app 'git status --porcelain | wc -l' </dev/null) files $(on_app 'git status --porcelain | tr "\n" " "' </dev/null)"
  echo "test:       $TEST"
  echo "mode:       $MODE"
  echo "pool:       $POOL"
  echo "events:     $EVENTS x $SEATS_PER_EVENT seats; $BUYERS_PER_EVENT buyers per event; walk-away $WALK_AWAY"
  echo "warm-up:    $WARMUP_RATE buyers/s for $WARMUP_MINUTES min ($WARMUP_EVENTS events), then $COOLDOWN s cooldown"
  if [[ "$TEST" == "soak" ]]; then
    echo "load:       $RATE buyers/s for $DURATION min, then $TAIL_MINUTES min of sampling without load"
  else
    echo "load:       $START_RATE buyers/s, +$STEP every $STEP_SECONDS s, $STEPS steps"
  fi
  echo "app vm:     $(on_app "$VM_SIZE_CMD" </dev/null) / $(on_app 'nproc' </dev/null) vCPU / $(on_app "lscpu | sed -n 's/^Model name: *//p'" </dev/null)"
  echo "load vm:    $(eval "$VM_SIZE_CMD") / $(nproc) vCPU / $(lscpu | sed -n 's/^Model name: *//p')"
  echo "k6:         $K6_IMAGE, web dashboard $DASHBOARD"
  echo "override:   $(on_app 'if [ -f compose.override.yaml ]; then tr "\n" " " < compose.override.yaml; else echo none; fi' </dev/null)"
} >"$RAW/metadata.txt"
cat "$RAW/metadata.txt"

log "Fresh database and Redis"
on_app "docker compose --profile app down -v" </dev/null >/dev/null 2>&1
on_app "docker compose up -d postgres redis-holds" </dev/null >/dev/null 2>&1
wait_healthy ticketstorm-postgres-1 120
wait_healthy ticketstorm-redis-holds-1 120

log "Starting app: profiles local,soak, $EVENTS soak events, mode=$MODE pool=$POOL"
on_app "SPRING_PROFILES_ACTIVE=local,soak SOAK_EVENTS=$EVENTS LOCKING_MODE=$MODE POOL_SIZE=$POOL docker compose --profile app up -d --no-deps --force-recreate app" </dev/null >/dev/null 2>&1
wait_healthy ticketstorm-app-1 1800

actual_pool="$(curl -fsS "http://$APP_HOST:8080/actuator/prometheus" | awk '/^hikaricp_connections_max\{/ {print $NF; exit}')"
[[ "${actual_pool%.*}" == "$POOL" ]] || die "App reports a pool of '$actual_pool' connections, expected $POOL"
actual_mode="$(on_app "docker inspect --format '{{range .Config.Env}}{{println .}}{{end}}' ticketstorm-app-1" </dev/null |
  sed -n 's/^TICKETSTORM_INVENTORY_LOCKING_MODE=//p')"
[[ "$actual_mode" == "$MODE" ]] || die "App runs in mode '$actual_mode', expected $MODE"
log "Confirmed: mode=$actual_mode pool=${actual_pool%.*}"

log "Waiting for inventory: catalog | with seats | seats | incomplete publications"
deadline=$((SECONDS + 1800))
while :; do
  IFS='|' read -r catalog with_seats seats incomplete < <(psql_app_at soak-progress.sql | tr -d '\r')
  log "  $catalog | $with_seats | $seats | $incomplete"
  [[ "$catalog" -ge "$EVENTS" && "$with_seats" -eq "$catalog" && "$seats" -eq $((catalog * SEATS_PER_EVENT)) && "$incomplete" -eq 0 ]] && break
  [[ "$SECONDS" -lt "$deadline" ]] || die "Inventory not ready within 30 min; check the app logs"
  sleep 10
done
echo "seeded:     $catalog events, $seats seats" >>"$RAW/metadata.txt"

# Seeding left dead rows and stale statistics: clean them up so the test doesn't start with an autovacuum.
echo "VACUUM ANALYZE;" | psql_app_stdin "" >/dev/null
mkdir -p "$SCRIPT_DIR/data" # gitignored, so missing on a fresh clone
psql_app_at export-events.sql >"$SCRIPT_DIR/data/events.json"
exported="$(grep -o '"eventId"' "$SCRIPT_DIR/data/events.json" | wc -l)"
[[ "$exported" -eq "$catalog" ]] || die "Exported $exported events, expected $catalog"
log "Exported $exported events to data/events.json"

log "Warm-up: $WARMUP_RATE buyers/s for $WARMUP_MINUTES min"
mkdir -p "$RAW/warmup"
monitor_load_start "$RAW/warmup"
run_k6 warmup soak.js -e RATE="$WARMUP_RATE" -e DURATION_MINUTES="$WARMUP_MINUTES" -e START_EVENT=0
monitor_load_stop "$RAW/warmup"
log "Cooldown: $COOLDOWN s"
sleep "$COOLDOWN"

mon="$RAW/main"
snapshot "$mon" before
on_app "bash ~/monitor-app.sh start main" </dev/null
monitor_load_start "$mon"
monitor_long_start "$mon"
sleep 10 # some idle samples before the load

if [[ "$TEST" == "soak" ]]; then
  log "Soak: $RATE buyers/s for $DURATION min, from event $WARMUP_EVENTS"
  run_k6 main soak.js -e RATE="$RATE" -e DURATION_MINUTES="$DURATION" -e START_EVENT="$WARMUP_EVENTS"
else
  log "Capacity: $START_RATE buyers/s, +$STEP every $STEP_SECONDS s, $STEPS steps, from event $WARMUP_EVENTS"
  run_k6 main capacity.js -e START_RATE="$START_RATE" -e STEP="$STEP" -e STEPS="$STEPS" \
    -e STEP_SECONDS="$STEP_SECONDS" -e START_EVENT="$WARMUP_EVENTS"
fi

if [[ "$TAIL_MINUTES" -gt 0 ]]; then
  log "Load stopped; sampling for $TAIL_MINUTES more min (abandoned holds should expire)"
  sleep $((TAIL_MINUTES * 60))
fi
sleep 10
monitor_long_stop "$mon"
monitor_load_stop "$mon"
on_app "bash ~/monitor-app.sh stop main" </dev/null
on_app "tar -C /tmp/ticketstorm-monitor/main -cf - ." </dev/null | tar -C "$mon" -xf -
snapshot "$mon" after

verify="$(psql_app verify.sql)"
echo "$verify" | tee -a "$RAW/main.txt"
oversold="$(echo "$verify" | awk -F'|' '/^ *[0-9]+ *\| *[0-9]+ *\| *[0-9]+ *$/ {gsub(/ /, "", $3); print $3; exit}')"
[[ -n "$oversold" ]] || die "Could not read verify.sql output"
[[ "$oversold" == "0" ]] || die "Oversold seats detected: $oversold"

log "Done. Logs in $RAW"

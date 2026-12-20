#!/usr/bin/env bash
# Runs one benchmark series in the cloud. Runs on the load VM (k6 runs here)
# and drives the app VM over SSH on the private network.
#
# Same procedure as run-series-local.ps1: recreate the app (cold JVM) in the
# requested mode and pool size, discard warm-up runs, reset before and verify
# after every run, stop the series on any oversold seat.
#
#   ./run-series-cloud.sh --mode pessimistic --event-id 01a27ec5-...
#
# Options (defaults): --buyers 1000  --pool 10  --warmups 15  --runs 5
#                     --warmup-cooldown 5  --run-cooldown 60  --app-host 172.16.0.4
#                     --tag NAME (appended to the series folder name, e.g. obs-off)
#
# Warm-ups run close together: each burst gives the JVM only ~2 s of work, so the
# JIT needs many of them. Every measured run, the first included, follows a full
# --run-cooldown, so all measured runs start from the same state.
# Needs: data/seats.json, Docker, and SSH from this VM to the app VM
# with the key ~/.ssh/to_app.
#
# Around every run, resource monitors record what each component was doing
# (see monitor-app.sh); they go into results/raw/SERIES/LABEL/ next to the k6 log.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APP_KEY="$HOME/.ssh/to_app"
K6_IMAGE="grafana/k6:2.4.0"

MODE=""
EVENT_ID=""
BUYERS=1000
POOL=10
WARMUPS=15
RUNS=5
WARMUP_COOLDOWN=5
RUN_COOLDOWN=60
APP_HOST="172.16.0.4"
TAG=""

log() { printf '[%s] %s\n' "$(date -u +%H:%M:%S)" "$*"; }
die() { log "ERROR: $*" >&2; exit 1; }

while [[ $# -gt 0 ]]; do
  case "$1" in
    --mode) MODE="$2"; shift 2 ;;
    --event-id) EVENT_ID="$2"; shift 2 ;;
    --buyers) BUYERS="$2"; shift 2 ;;
    --pool) POOL="$2"; shift 2 ;;
    --warmups) WARMUPS="$2"; shift 2 ;;
    --runs) RUNS="$2"; shift 2 ;;
    --warmup-cooldown) WARMUP_COOLDOWN="$2"; shift 2 ;;
    --run-cooldown | --cooldown) RUN_COOLDOWN="$2"; shift 2 ;;
    --app-host) APP_HOST="$2"; shift 2 ;;
    --tag) TAG="$2"; shift 2 ;;
    *) die "Unknown option: $1" ;;
  esac
done

[[ "$MODE" == "pessimistic" || "$MODE" == "optimistic" || "$MODE" == "conditional" ]] ||
  die "--mode must be pessimistic, optimistic or conditional"
[[ -n "$EVENT_ID" ]] || die "--event-id is required"
[[ -f "$SCRIPT_DIR/data/seats.json" ]] || die "data/seats.json not found"

# Runs a command on the app VM, inside the repo's docker/ folder.
on_app() {
  ssh -i "$APP_KEY" -o BatchMode=yes -o ConnectTimeout=10 "azureuser@$APP_HOST" \
    "cd ~/ticketstorm/docker && $1"
}
# Feeds a file from sql/ to psql in the app VM's PostgreSQL container.
psql_app() {
  on_app "docker compose exec -T postgres sh -c 'psql -U \"\$POSTGRES_USER\" -d \"\$POSTGRES_DB\" -v ON_ERROR_STOP=1'" \
    <"$SCRIPT_DIR/sql/$1"
}
# Azure's instance metadata service: every VM can ask it for its own size.
VM_SIZE_CMD="curl -fsS --max-time 5 -H Metadata:true 'http://169.254.169.254/metadata/instance/compute/vmSize?api-version=2021-02-01&format=text'"

# Load VM side of the monitor: whole-VM CPU (k6 must not be the bottleneck)
# and, from the app's metrics endpoint: connection pool, process CPU, JVM uptime,
# total JIT compilation time (stops growing once the JIT has stabilised) and GC.
monitor_load_start() {
  local dir="$1"
  vmstat -t 1 >"$dir/load-vmstat.txt" 2>&1 &
  echo $! >"$dir/.vmstat.pid"
  (
    while [[ ! -f "$dir/.stop" ]]; do
      date -u +%H:%M:%S
      curl -fsS --max-time 1 "http://$APP_HOST:8080/actuator/prometheus" |
        grep -E '^(hikaricp_connections_(active|pending|(acquire|usage)_seconds_(count|sum|max))|process_cpu_usage|process_uptime_seconds|jvm_compilation_time_ms_total|jvm_gc_pause_seconds_(count|sum))' || true
      sleep 1
    done
  ) >"$dir/app-metrics.txt" 2>&1 &
}
monitor_load_stop() {
  local dir="$1"
  touch "$dir/.stop"
  kill "$(cat "$dir/.vmstat.pid")" 2>/dev/null || true
  sleep 2
  rm -f "$dir/.stop" "$dir/.vmstat.pid"
}
# Cumulative Redis and PostgreSQL counters, saved before and after each run.
snapshot() {
  local dir="$1" when="$2"
  on_app "docker compose exec -T redis-holds redis-cli INFO all" </dev/null >"$dir/redis-info-$when.txt"
  psql_app stats.sql >"$dir/pg-stats-$when.txt"
}

on_app true </dev/null || die "Cannot reach the app VM at $APP_HOST over SSH"
scp -q -i "$APP_KEY" "$SCRIPT_DIR/monitor-app.sh" "azureuser@$APP_HOST:monitor-app.sh"

# Every series gets its own folder, so earlier logs are never overwritten.
SERIES="$(date -u +%Y%m%d-%H%M)-cloud-$MODE-pool$POOL-$BUYERS${TAG:+-$TAG}"
RAW="$SCRIPT_DIR/results/raw/$SERIES"
mkdir -p "$RAW"
chmod 777 "$RAW" # the k6 container runs as a different user and writes HTML reports here

# Record what produced these numbers, hardware included.
{
  echo "series:     $SERIES"
  echo "date:       $(date -u +%Y-%m-%dT%H:%M:%SZ)"
  echo "commit:     $(on_app 'git rev-parse HEAD')"
  echo "mode:       $MODE"
  echo "pool:       $POOL"
  echo "buyers:     $BUYERS"
  echo "warmups:    $WARMUPS"
  echo "runs:       $RUNS"
  echo "cooldown:   $WARMUP_COOLDOWN s after warm-ups, $RUN_COOLDOWN s before every measured run"
  echo "app vm:     $(on_app "$VM_SIZE_CMD") / $(on_app 'nproc') vCPU / $(on_app "lscpu | sed -n 's/^Model name: *//p'")"
  echo "load vm:    $(eval "$VM_SIZE_CMD") / $(nproc) vCPU / $(lscpu | sed -n 's/^Model name: *//p')"
  echo "k6:         $K6_IMAGE"
  echo "override:   $(on_app 'tr "\n" " " < compose.override.yaml 2>/dev/null || echo none' </dev/null)"
} >"$RAW/metadata.txt"
cat "$RAW/metadata.txt"

# Same starting point for every series: a freshly started (cold) app.
# --no-deps: PostgreSQL and Redis keep running; only the app is recreated.
log "Recreating app: mode=$MODE pool=$POOL"
on_app "LOCKING_MODE=$MODE POOL_SIZE=$POOL docker compose --profile app up -d --no-deps --force-recreate app" >/dev/null
for attempt in $(seq 1 90); do
  health="$(on_app "docker inspect --format '{{.State.Health.Status}}' ticketstorm-app-1" || true)"
  [[ "$health" == "healthy" ]] && break
  [[ "$attempt" -eq 90 ]] && die "App did not become healthy within 3 minutes"
  sleep 2
done

# Fail fast if the app is not running with the requested settings.
actual_pool="$(curl -fsS "http://$APP_HOST:8080/actuator/prometheus" | awk '/^hikaricp_connections_max\{/ {print $NF; exit}')"
[[ "${actual_pool%.*}" == "$POOL" ]] || die "App reports a pool of '$actual_pool' connections, expected $POOL"
actual_mode="$(on_app "docker inspect --format '{{range .Config.Env}}{{println .}}{{end}}' ticketstorm-app-1" |
  sed -n 's/^TICKETSTORM_INVENTORY_LOCKING_MODE=//p')"
[[ "$actual_mode" == "$MODE" ]] || die "App runs in mode '$actual_mode', expected $MODE"
log "Confirmed: mode=$actual_mode pool=${actual_pool%.*}"

# Evidence for the observability switch: Spring Modulith publishes module metrics
# only while its observability is on.
modulith_lines="$(curl -fsS "http://$APP_HOST:8080/actuator/prometheus" | grep -ci modul || true)"
echo "modulith metric lines after startup: $modulith_lines" >>"$RAW/metadata.txt"
log "Modulith metric lines: $modulith_lines"

total=$((WARMUPS + RUNS))
for i in $(seq 1 "$total"); do
  if [[ "$i" -le "$WARMUPS" ]]; then label="warmup$i"; else label="run$((i - WARMUPS))"; fi
  run_log="$RAW/$label.txt"
  log "== $SERIES $label"

  psql_app reset.sql >/dev/null
  on_app "docker compose exec -T redis-holds redis-cli FLUSHDB" </dev/null >/dev/null

  mon="$RAW/$label"
  mkdir -p "$mon"
  snapshot "$mon" before
  on_app "bash ~/monitor-app.sh start $label" </dev/null
  monitor_load_start "$mon"
  sleep 2 # a few idle samples before the spike

  # k6 exits non-zero when a threshold is crossed; that is a result, not a failure of the series.
  set +e
  docker run --rm --network host \
    -v "$SCRIPT_DIR":/scripts:ro -v "$RAW":/out -w /scripts \
    -e BASE_URL="http://$APP_HOST:8080/api/v1" -e EVENT_ID="$EVENT_ID" -e BUYERS="$BUYERS" \
    -e K6_WEB_DASHBOARD=true -e K6_WEB_DASHBOARD_PERIOD=1s -e K6_WEB_DASHBOARD_EXPORT="/out/$label.html" \
    "$K6_IMAGE" run --summary-mode=full spike.js 2>&1 | tee "$run_log"
  k6_exit="${PIPESTATUS[0]}"
  set -e
  echo "k6 exit code: $k6_exit" >>"$run_log"

  sleep 2 # a few samples after the spike
  monitor_load_stop "$mon"
  on_app "bash ~/monitor-app.sh stop $label" </dev/null
  on_app "tar -C /tmp/ticketstorm-monitor/$label -cf - ." </dev/null | tar -C "$mon" -xf -
  snapshot "$mon" after

  verify="$(psql_app verify.sql)"
  echo "$verify" | tee -a "$run_log"

  # A run that oversold is never a data point: stop the series.
  oversold="$(echo "$verify" | awk -F'|' '/^ *[0-9]+ *\| *[0-9]+ *\| *[0-9]+ *$/ {gsub(/ /, "", $3); print $3; exit}')"
  [[ -n "$oversold" ]] || die "Could not read verify.sql output in $label; series aborted"
  [[ "$oversold" == "0" ]] || die "Oversold seats detected ($oversold) in $label; series aborted"

  # A run with no sales or with unexpected responses means the test itself is broken
  # (wrong event ID, app error), not that the system is slow: never keep it as data.
  sold="$(awk '/^ *sales_confirmed\.\./ {print $2; exit}' "$run_log")"
  unexpected="$(awk '/^ *unexpected_responses\.\./ {print $2; exit}' "$run_log")"
  [[ "${sold:-0}" -gt 0 ]] || die "No sales confirmed in $label; check the event ID and the app logs"
  [[ "${unexpected:-0}" -eq 0 ]] || die "$unexpected unexpected responses in $label; series aborted"

  # The pause before the next run: short between warm-ups, full before every measured run.
  if [[ "$i" -lt "$total" ]]; then
    if [[ "$((i + 1))" -le "$WARMUPS" ]]; then sleep "$WARMUP_COOLDOWN"; else sleep "$RUN_COOLDOWN"; fi
  fi
done

log "Done. Logs in $RAW"

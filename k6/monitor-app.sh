#!/usr/bin/env bash
# Resource monitor for the app VM. run-series-cloud.sh copies it to the app VM
# and calls it around every k6 run:
#
#   bash ~/monitor-app.sh start LABEL
#   bash ~/monitor-app.sh stop LABEL
#
# Writes to /tmp/ticketstorm-monitor/LABEL/:
#   app-vmstat.txt        whole-VM CPU (user, system, idle, steal), memory, run queue; every second
#   app-docker-stats.txt  CPU and memory per container; one sample every ~2 s
#   pg-activity.txt       PostgreSQL client sessions: active, waiting on a lock, idle in transaction; every second
set -euo pipefail

action="${1:?start or stop}"
label="${2:?label}"
dir="/tmp/ticketstorm-monitor/$label"
cd ~/ticketstorm/docker

case "$action" in
  start)
    rm -rf "$dir"
    mkdir -p "$dir"

    nohup vmstat -t 1 >"$dir/app-vmstat.txt" 2>&1 </dev/null &
    echo $! >"$dir/vmstat.pid"

    cat >"$dir/docker-stats-loop.sh" <<'EOF'
while [ ! -f "$1/stop" ]; do
  docker stats --no-stream --format '{{.Name}} {{.CPUPerc}} {{.MemUsage}}' | sed "s/^/$(date -u +%H:%M:%S) /"
done
EOF
    nohup bash "$dir/docker-stats-loop.sh" "$dir" >"$dir/app-docker-stats.txt" 2>&1 </dev/null &

    # Runs inside the PostgreSQL container, so each sample is one psql call, not one docker exec.
    docker compose exec -T postgres sh -c 'cat > /tmp/pg-monitor.sh' <<'EOF'
rm -f /tmp/stop-monitor /tmp/pg-activity.txt
while [ ! -f /tmp/stop-monitor ]; do
  psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -At -F ' ' -c "SELECT to_char(clock_timestamp(), 'HH24:MI:SS'), count(*) FILTER (WHERE state = 'active'), count(*) FILTER (WHERE wait_event_type = 'Lock'), count(*) FILTER (WHERE state = 'idle in transaction') FROM pg_stat_activity WHERE backend_type = 'client backend'" >>/tmp/pg-activity.txt
  sleep 1
done
EOF
    docker compose exec -d postgres sh /tmp/pg-monitor.sh
    ;;

  stop)
    touch "$dir/stop"
    docker compose exec -T postgres touch /tmp/stop-monitor </dev/null
    kill "$(cat "$dir/vmstat.pid")" 2>/dev/null || true
    sleep 3 # let both loops finish their current sample
    {
      echo "time active lock_waits idle_in_transaction   (counts include the monitor's own query)"
      docker compose exec -T postgres cat /tmp/pg-activity.txt </dev/null
    } >"$dir/pg-activity.txt"
    rm -f "$dir/stop" "$dir/vmstat.pid" "$dir/docker-stats-loop.sh"
    ;;

  *)
    echo "Usage: $0 start|stop LABEL" >&2
    exit 2
    ;;
esac

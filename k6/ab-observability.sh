#!/usr/bin/env bash
# A/B test: Spring Modulith observability on vs off, interleaved (on, off, on, off)
# so that slow drift in the environment affects both sides equally.
# Runs on the load VM; switches the app VM's compose.override.yaml between series.
#
#   ./ab-observability.sh EVENT_ID [MODE]      (default mode: pessimistic)
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
EVENT_ID="${1:?Usage: $0 EVENT_ID [MODE]}"
MODE="${2:-pessimistic}"
APP_KEY="$HOME/.ssh/to_app"
APP_HOST="172.16.0.4"

on_app() {
  ssh -i "$APP_KEY" -o BatchMode=yes -o ConnectTimeout=10 "azureuser@$APP_HOST" \
    "cd ~/ticketstorm/docker && $1" </dev/null
}

# Whatever happens, leave the app VM without an override.
trap 'on_app "rm -f compose.override.yaml" || true' EXIT

for variant in on off on off; do
  if [[ "$variant" == "off" ]]; then
    on_app "printf 'services:\n  app:\n    environment:\n      MANAGEMENT_TRACING_ENABLED: \"false\"\n' > compose.override.yaml"
  else
    on_app "rm -f compose.override.yaml"
  fi
  echo "===== observability $variant"
  "$SCRIPT_DIR/run-series-cloud.sh" --mode "$MODE" --event-id "$EVENT_ID" --tag "obs-$variant"
done

echo "===== A/B done"

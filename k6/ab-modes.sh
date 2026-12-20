#!/usr/bin/env bash
# A/B test between two locking modes, interleaved (A, B, A, B) so that slow drift
# in the environment affects both sides equally. Runs on the load VM.
#
#   ./ab-modes.sh EVENT_ID [MODE_A] [MODE_B]      (defaults: pessimistic conditional)
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
EVENT_ID="${1:?Usage: $0 EVENT_ID [MODE_A] [MODE_B]}"
MODE_A="${2:-pessimistic}"
MODE_B="${3:-conditional}"

for mode in "$MODE_A" "$MODE_B" "$MODE_A" "$MODE_B"; do
  echo "===== mode $mode"
  "$SCRIPT_DIR/run-series-cloud.sh" --mode "$mode" --event-id "$EVENT_ID" --tag "ab-$mode"
done

echo "===== A/B done"

#!/usr/bin/env bash
# Runs sync-lag.js against each episode 1-3 strategy and prints the lag from a price change to the search copy.
#
#   ./gradlew :key-technologies:change-data-capture:bootRun     # in another terminal
#   load-tests/change-data-capture/measure.sh
#   DURATION=60s RATE=50 load-tests/change-data-capture/measure.sh
#
# Note the hardware in the module README next to the numbers.
set -euo pipefail
cd "$(dirname "$0")"

DURATION=${DURATION:-30s}
RATE=${RATE:-20}
OUT=${OUT:-results}
mkdir -p -- "$OUT"
rm -f -- "$OUT"/sync-lag-*   # only this script's own files; never summarise an earlier run

for s in dual-write poll-updated-at cdc; do
  echo "== $s"
  k6 run -q -e STRATEGY="$s" -e DURATION="$DURATION" -e RATE="$RATE" \
    --summary-export "$OUT/sync-lag-$s.json" sync-lag.js > "$OUT/sync-lag-$s.log" 2>&1
done

python3 - "$OUT" <<'PY'
import json, pathlib, sys
out = pathlib.Path(sys.argv[1])
print(f"{'strategy':18} {'synced':>7} {'never':>6} {'failed':>7} {'lag p50 ms':>11} {'lag p99 ms':>11} {'reprice p99 ms':>15}")
for f in sorted(out.glob('*.json')):
    m = json.loads(f.read_text())['metrics']
    lag = m.get('sync_lag_ms', {})
    never = m.get('never_synced', {}).get('count', 0)
    failed = m.get('write_failed', {}).get('count', 0)
    reprice = m.get('http_req_duration{name:reprice}', {})
    print(f"{f.stem.removeprefix('sync-lag-'):18} {lag.get('count', 0):7} {never:6} {failed:7} "
          f"{lag.get('med', 0):11.1f} {lag.get('p(99)', 0):11.1f} {reprice.get('p(99)', 0):15.1f}")
PY

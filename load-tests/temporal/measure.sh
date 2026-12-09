#!/usr/bin/env bash
# Runs every k6 script against each of its strategies and keeps the summaries plus what Temporal
# reported (printed by each script's teardown) under results/.
#
#   ./gradlew :key-technologies:temporal:bootRun      # in another terminal
#   load-tests/temporal/measure.sh
#   DURATION=60s load-tests/temporal/measure.sh
#
# Note the hardware in the module README next to the numbers.
set -euo pipefail
cd "$(dirname "$0")"

DURATION=${DURATION:-30s}
OUT=${OUT:-results}
[[ "$DURATION" =~ ^([0-9]+(ms|s|m|h))+$ ]] || { echo "DURATION must look like 30s, 2m, 1h or 1m30s, not '$DURATION'" >&2; exit 1; }
mkdir -p "$OUT"
rm -f "$OUT"/*.json "$OUT"/*.log   # never summarise an earlier run's files

run() { # script strategy
  echo "== $1 / $2"
  local log="$OUT/${1%.js}-$2.log"
  k6 run -q -e STRATEGY="$2" -e DURATION="$DURATION" --summary-export "$OUT/${1%.js}-$2.json" "$1" > "$log" 2>&1
  grep -E "$2: " "$log" || true
}

run orders.js workflow
for s in hold-in-activity durable-timer; do run holds.js "$s"; done
for s in dispatcher-singleton ride-per-workflow; do run rides.js "$s"; done

python3 - "$OUT" <<'PY'
import json, pathlib, sys
out = pathlib.Path(sys.argv[1])
print(f"{'run':32} {'req/s':>8} {'p50 ms':>8} {'p99 ms':>8}  {'requests':>8}")
for f in sorted(out.glob('*.json')):
    m = json.loads(f.read_text())['metrics']
    d = next(v for k, v in m.items() if k.startswith('http_req_duration{name:'))
    print(f"{f.stem:32} {m['http_reqs']['rate']:8.1f} {d['med']:8.1f} {d['p(99)']:8.1f}  {m['http_reqs']['count']:8d}")
PY

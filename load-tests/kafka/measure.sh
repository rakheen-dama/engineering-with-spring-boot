#!/usr/bin/env bash
# Runs every k6 script against each of its strategies and keeps the summaries plus what Kafka reported
# (printed by the scripts) under results/.
#
#   ./gradlew :key-technologies:kafka:bootRun      # in another terminal
#   load-tests/kafka/measure.sh
#   DURATION=60s load-tests/kafka/measure.sh
#
# Note the hardware in the module README next to the numbers.
set -euo pipefail
cd "$(dirname "$0")"

DURATION=${DURATION:-30s}
OUT=${OUT:-results}
rm -rf "$OUT" && mkdir -p "$OUT"   # never summarise an earlier run's files

run() { # script strategy
  echo "== $1 / $2"
  local log="$OUT/${1%.js}-$2.log"
  k6 run -q -e STRATEGY="$2" -e DURATION="$DURATION" --summary-export "$OUT/${1%.js}-$2.json" "$1" > "$log" 2>&1
  grep -E "$2: " "$log" || true
}

for s in unkeyed merchant-key parcel-key; do run scans.js "$s"; done
for s in acks-1 acks-all; do run acks.js "$s"; done
for s in send-each batched; do run imports.js "$s"; done

python3 - "$OUT" <<'PY'
import json, pathlib, sys
out = pathlib.Path(sys.argv[1])
print(f"{'run':28} {'req/s':>8} {'p50 ms':>8} {'p99 ms':>8} {'failed':>7}")
for f in sorted(out.glob('*.json')):
    m = json.loads(f.read_text())['metrics']
    d = next(v for k, v in m.items() if k.startswith('http_req_duration{name:'))
    failed = m.get('http_req_failed', {}).get('value', 0)
    print(f"{f.stem:28} {m['http_reqs']['rate']:8.1f} {d['med']:8.1f} {d['p(99)']:8.1f} {failed:7.2%}")
PY

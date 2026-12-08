#!/usr/bin/env bash
# Runs every k6 script against each of its strategies and keeps the summaries plus what Elasticsearch
# reported (printed by each script's teardown) under results/.
#
#   ./gradlew :key-technologies:elasticsearch:bootRun      # in another terminal
#   load-tests/elasticsearch/measure.sh
#   DURATION=60s load-tests/elasticsearch/measure.sh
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
  # A failing k6 run stops the script (set -e); only the grep below may find nothing (deep-pages.js prints no stats).
  k6 run -q -e STRATEGY="$2" -e DURATION="$DURATION" --summary-export "$OUT/${1%.js}-$2.json" "$1" > "$log" 2>&1
  grep -E "$2: " "$log" || true
}

for s in refresh-every-write wait-for get-by-id; do run fresh-writes.js "$s"; done
for s in per-event-update buffered-bulk; do run likes.js "$s"; done
for s in from-size search-after pit; do run deep-pages.js "$s"; done

python3 - "$OUT" <<'PY'
import json, pathlib, sys
out = pathlib.Path(sys.argv[1])
print(f"{'run':40} {'req/s':>8} {'p50 ms':>8} {'p99 ms':>8}")
for f in sorted(out.glob('*.json')):
    m = json.loads(f.read_text())['metrics']
    d = next(v for k, v in m.items() if k.startswith('http_req_duration{name:'))
    print(f"{f.stem:40} {m['http_reqs']['rate']:8.1f} {d['med']:8.1f} {d['p(99)']:8.1f}")
PY

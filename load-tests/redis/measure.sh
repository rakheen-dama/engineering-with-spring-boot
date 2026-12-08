#!/usr/bin/env bash
# Runs every k6 script against each of its strategies and keeps the summaries plus what Redis
# reported (printed by each script's teardown) under results/.
#
#   ./gradlew :key-technologies:redis:bootRun      # in another terminal
#   load-tests/redis/measure.sh
#   DURATION=60s load-tests/redis/measure.sh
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
  grep -E "$2: " "$log" || true   # rate-limit.js prints nothing in its teardown
}

for s in get-set incr; do run counter.js "$s"; done
for s in fixed-naive fixed sliding; do run rate-limit.js "$s"; done
for s in scan-sort zset; do run leaderboard.js "$s"; done
for s in hot-single hot-copies; do run hot-key.js "$s"; done

python3 - "$OUT" "$DURATION" <<'PY'
import json, pathlib, re, sys
out = pathlib.Path(sys.argv[1])
seconds = int(sys.argv[2][:-1]) * (60 if sys.argv[2].endswith('m') else 1)   # DURATION: 30s, 2m
print(f"{'run':28} {'req/s':>8} {'p50 ms':>8} {'p99 ms':>8}  extra")
for f in sorted(out.glob('*.json')):
    m = json.loads(f.read_text())['metrics']
    d = next(v for k, v in m.items() if k.startswith('http_req_duration{name:'))
    extra = ''
    if 'views_sent' in m: extra = f"views counted by the app: {m['views_sent']['count']}"
    if 'allowed' in m: extra = f"allowed/s: {m['allowed']['rate']:.1f}, refused/s: {m.get('refused', {}).get('rate', 0):.1f}"
    if 'http_reqs{name:top}' in m:
        log = f.with_suffix('.log').read_text()
        delta = int(re.search(r'total_net_output_bytes_delta=(\d+)', log).group(1))
        extra = f"bytes Redis sent per top-10 read: {delta / m['http_reqs{name:top}']['count']:.0f}"
    # leaderboard.js seeds players in setup(): count only the reads, over the scenario's own duration
    rate = m['http_reqs{name:top}']['count'] / seconds if 'http_reqs{name:top}' in m else m['http_reqs']['rate']
    print(f"{f.stem:28} {rate:8.1f} {d['med']:8.1f} {d['p(99)']:8.1f}  {extra}")
PY

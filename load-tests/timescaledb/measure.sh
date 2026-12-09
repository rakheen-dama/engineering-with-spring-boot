#!/usr/bin/env bash
# Runs every k6 script against each of its strategies and keeps the summaries under results/, then prints a
# table and the capstone's bytes on disk per tier.
#
#   ./gradlew :key-technologies:timescaledb:bootRun      # in another terminal
#   load-tests/timescaledb/measure.sh
#   DURATION=60s load-tests/timescaledb/measure.sh
#
# Note the hardware in the module README next to the numbers.
set -euo pipefail
cd "$(dirname "$0")"

BASE=${BASE_URL:-http://localhost:8080}
DURATION=${DURATION:-30s}
OUT=${OUT:-results}
[[ "$DURATION" =~ ^([0-9]+(ms|s|m|h))+$ ]] || { echo "DURATION must look like 30s, 2m, 1h or 1m30s, not '$DURATION'" >&2; exit 1; }
mkdir -p "$OUT"
rm -f "$OUT"/*.json "$OUT"/*.log "$OUT"/*.txt

INCOMPLETE=()
run() { # name script strategy [extra k6 args...]
  local name=$1 script=$2 strategy=$3 status=0; shift 3
  echo "== $name / $strategy"
  k6 run -q -e STRATEGY="$strategy" -e DURATION="$DURATION" "$@" --summary-export "$OUT/$name-$strategy.json" "$script" \
    > "$OUT/$name-$strategy.log" 2>&1 || status=$?
  # Keep going so the other strategies are measured, but remember a run that failed or left no summary (an
  # aborted setup, say): it would otherwise just be missing from the table.
  if [[ $status -ne 0 || ! -s "$OUT/$name-$strategy.json" ]]; then
    INCOMPLETE+=("$name-$strategy (k6 exit $status, see $OUT/$name-$strategy.log)")
  fi
}

for s in raw-scan avg-of-avgs rollup; do run hourly charts.js "$s" -e CHART=hourly; done
for s in no-bloom bloom; do run lookup lookups.js "$s"; done
for s in single-tier tiered; do
  run month charts.js "$s" -e CHART=month
  curl -s "$BASE/monitoring/footprint?strategy=$s" > "$OUT/footprint-$s.txt"
done
run ingest ingest.js tiered

python3 - "$OUT" "$DURATION" <<'PY'
import json, pathlib, re, sys
out = pathlib.Path(sys.argv[1])
# k6's http_reqs rate divides by the whole run, setup included, and the month's setup replays 30 days. Served/s
# divides the iterations by the scenario's duration instead.
units = {'ms': 0.001, 's': 1, 'm': 60, 'h': 3600}
seconds = sum(int(n) * units[u] for n, u in re.findall(r'(\d+)(ms|s|m|h)', sys.argv[2]))
print(f"{'run':24} {'served/s':>9} {'dropped':>8} {'p50 ms':>8} {'p99 ms':>8} {'failed':>7}")
for f in sorted(out.glob('*.json')):
    m = json.loads(f.read_text())['metrics']
    d = next(v for k, v in m.items() if k.startswith('http_req_duration{name:'))
    served = m['iterations']['count'] / seconds
    dropped = m.get('dropped_iterations', {}).get('count', 0)
    print(f"{f.stem:24} {served:9.1f} {dropped:8} {d['med']:8.1f} {d['p(99)']:8.1f} {m.get('checks', {}).get('fails', 0):7}")
for f in sorted(out.glob('footprint-*.txt')):
    print(f.stem, f.read_text())
PY

if (( ${#INCOMPLETE[@]} )); then
  echo "Incomplete runs, not in the table above:" >&2
  printf '  %s\n' "${INCOMPLETE[@]}" >&2
  exit 1
fi

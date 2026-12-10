#!/usr/bin/env bash
# Runs each k6 script against each of its strategies, keeps the summaries under results/ and prints a table.
#
#   ./gradlew :core-concepts:api-design:bootRun      # in another terminal (starts Postgres and Keycloak)
#   load-tests/api-design/measure.sh
#   DURATION=60s RATE=200 load-tests/api-design/measure.sh
#
# Note the hardware in the module README next to the numbers.
set -euo pipefail
cd "$(dirname "$0")"

DURATION=${DURATION:-30s}
OUT=${OUT:-results}
[[ "$DURATION" =~ ^([0-9]+(ms|s|m|h))+$ ]] || { echo "DURATION must look like 30s, 2m or 1m30s, not '$DURATION'" >&2; exit 1; }
mkdir -p "$OUT"
rm -f "$OUT"/*.json "$OUT"/*.log

INCOMPLETE=()
run() { # name script strategy
  local name=$1 script=$2 strategy=$3 status=0
  echo "== $name / $strategy"
  k6 run -q -e STRATEGY="$strategy" -e DURATION="$DURATION" --summary-export "$OUT/$name-$strategy.json" "$script" \
    > "$OUT/$name-$strategy.log" 2>&1 || status=$?
  if [[ $status -ne 0 || ! -s "$OUT/$name-$strategy.json" ]]; then
    INCOMPLETE+=("$name-$strategy (k6 exit $status, see $OUT/$name-$strategy.log)")
  fi
}

for s in offset cursor; do run pages pages.js "$s"; done
for s in rest-fixed rest-expand graphql; do run card card.js "$s"; done
for s in graphql-naive graphql-batched; do run graph graph.js "$s"; done

python3 - "$OUT" "$DURATION" <<'PY'
import json, pathlib, re, sys
out = pathlib.Path(sys.argv[1])
units = {'ms': 0.001, 's': 1, 'm': 60, 'h': 3600}
seconds = sum(int(n) * units[u] for n, u in re.findall(r'(\d+)(ms|s|m|h)', sys.argv[2]))
print(f"{'run':26} {'served/s':>9} {'dropped':>8} {'p50 ms':>8} {'p99 ms':>8} {'KB/iter':>8} {'failed':>7}")
for f in sorted(out.glob('*.json')):
    m = json.loads(f.read_text())['metrics']
    # One iteration is one thing a client does: a page, a GraphQL list, a whole card (two requests for rest-fixed).
    d = m['iteration_duration']
    iterations = m['iterations']['count']
    kb = m['data_received']['count'] / max(iterations, 1) / 1024
    dropped = m.get('dropped_iterations', {}).get('count', 0)
    print(f"{f.stem:26} {iterations / seconds:9.1f} {dropped:8} {d['med']:8.1f} {d['p(99)']:8.1f} {kb:8.1f} {m.get('checks', {}).get('fails', 0):7}")
PY

if (( ${#INCOMPLETE[@]} )); then
  echo "Incomplete runs, not in the table above:" >&2
  printf '  %s\n' "${INCOMPLETE[@]}" >&2
  exit 1
fi

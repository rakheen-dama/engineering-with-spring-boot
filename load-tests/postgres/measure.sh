#!/usr/bin/env bash
# Runs every k6 script against each of its strategies and keeps the summaries (and the bids teardown's
# fork count) under results/.
#
#   ./gradlew :key-technologies:postgres:bootRun      # in another terminal
#   load-tests/postgres/measure.sh
#   DURATION=60s load-tests/postgres/measure.sh
#
# Note the hardware in the module README next to the numbers.
set -euo pipefail
cd "$(dirname "$0")"

DURATION=${DURATION:-30s}
OUT=${OUT:-results}
[[ "$DURATION" =~ ^([0-9]+(ms|s|m|h))+$ ]] || { echo "DURATION must look like 30s, 2m, 1h or 1m30s, not '$DURATION'" >&2; exit 1; }
mkdir -p "$OUT"
rm -f "$OUT"/*.json "$OUT"/*.log

run() { # name script strategy [extra k6 args...]
  local name=$1 script=$2 strategy=$3; shift 3
  echo "== $name / $strategy"
  local log="$OUT/$name-$strategy.log"
  k6 run -q -e STRATEGY="$strategy" -e DURATION="$DURATION" "$@" --summary-export "$OUT/$name-$strategy.json" "$script" > "$log" 2>&1 || true
  grep -E "$strategy: " "$log" || true
}

for s in no-index composite covering; do run latest reads.js "$s" -e READ=latest; done
for s in partial-predicate-missing partial; do run member reads.js "$s" -e READ=member; done
for s in ilike tsvector-gin; do run search reads.js "$s" -e READ=search; done
for s in jsonb-arrow jsonb-containment; do run videos reads.js "$s" -e READ=videos; done
for s in haversine postgis-gist; do run nearby reads.js "$s" -e READ=nearby; done
for s in read-check-write for-update serializable-retry occ-version; do run bids bids.js "$s"; done
for s in connection-per-request pooled pgbouncer; do run connections connections.js "$s"; done

python3 - "$OUT" <<'PY'
import json, pathlib, re, sys
out = pathlib.Path(sys.argv[1])
print(f"{'run':42} {'req/s':>8} {'p50 ms':>8} {'p99 ms':>8} {'failed':>7}  extra")
for f in sorted(out.glob('*.json')):
    m = json.loads(f.read_text())['metrics']
    d = next(v for k, v in m.items() if k.startswith('http_req_duration{name:'))
    failed = m.get('checks', {}).get('fails', 0)
    log = f.with_suffix('.log').read_text()
    extra = ' '.join(re.findall(r'(accepted=\d+ forks=\d+)', log))
    if 'refused' in m or 'other_failures' in m:
        extra = f"refused (53300): {m.get('refused', {}).get('count', 0)}, other failures: {m.get('other_failures', {}).get('count', 0)}"
    print(f"{f.stem:42} {m['http_reqs']['rate']:8.1f} {d['med']:8.1f} {d['p(99)']:8.1f} {failed:7}  {extra}")
PY

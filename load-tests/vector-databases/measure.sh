#!/usr/bin/env bash
# Builds the strategies' own tables and collections, sweeps the recall knobs through the app's /recall endpoints,
# then runs search.js against every strategy and keeps the k6 summaries under results/.
#
#   ./gradlew :key-technologies:vector-databases:bootRun      # in another terminal
#   load-tests/vector-databases/measure.sh
#   DURATION=60s RATE=200 load-tests/vector-databases/measure.sh
#
# Note the hardware in the module README next to the numbers.
set -euo pipefail
cd "$(dirname "$0")"

BASE=${BASE_URL:-http://localhost:8080}
DURATION=${DURATION:-30s}
RATE=${RATE:-100}
OUT=${OUT:-results}
[[ "$DURATION" =~ ^([0-9]+(ms|s|m|h))+$ ]] || { echo "DURATION must look like 30s, 2m, 1h or 1m30s, not '$DURATION'" >&2; exit 1; }
[[ "$RATE" =~ ^[0-9]+$ ]] || { echo "RATE must be a number of requests per second, not '$RATE'" >&2; exit 1; }
mkdir -p "$OUT"
rm -f "$OUT"/*.json "$OUT"/*.log

echo "== building the strategies' tables and Qdrant collections (a few minutes the first time)"
for s in ivf-early ivf; do curl -fsS -XPUT "$BASE/points/ivf?strategy=$s" > /dev/null; done
curl -fsS -XPUT "$BASE/points/filtered?strategy=filter-index" > /dev/null
for s in qdrant-unindexed-filter qdrant-payload-index; do curl -fsS -XPUT "$BASE/qdrant?strategy=$s" > "$OUT/qdrant-$s.txt"; done

echo "== recall@10 over the 100 query vectors (what each knob buys)"
: > "$OUT/recall.txt"
report() { # label path: a failed request stops the script instead of printing an empty result
  local body
  body=$(curl -fsS "$BASE$2")
  echo "$1 $body" | tee -a "$OUT/recall.txt"
}
for ef in 10 20 40 100 200; do report "hnsw ef_search=$ef" "/points/nearest/recall?strategy=hnsw&ef=$ef"; done
for p in 1 3 10 30; do report "ivf probes=$p" "/points/ivf/recall?strategy=ivf&probes=$p"; done
report "ivf-early probes=10" "/points/ivf/recall?strategy=ivf-early"
for s in binary-only binary-rerank; do report "$s" "/points/compact/recall?strategy=$s"; done
report "index sizes" "/points/compact/sizes"
for s in qdrant-unindexed-filter qdrant-payload-index; do echo "$s $(cat "$OUT/qdrant-$s.txt")" | tee -a "$OUT/recall.txt"; done

command -v k6 > /dev/null || { echo "k6 is not installed" >&2; exit 1; }
missing=()
run() { # search strategy
  local search=$1 strategy=$2
  echo "== $search / $strategy"
  # k6 exits non-zero when checks fail, which a broken strategy may do; the summary is what must exist.
  k6 run -q -e SEARCH="$search" -e STRATEGY="$strategy" -e DURATION="$DURATION" -e RATE="$RATE" \
    --summary-export "$OUT/$search-$strategy.json" search.js > "$OUT/$search-$strategy.log" 2>&1 || true
  [[ -s "$OUT/$search-$strategy.json" ]] || missing+=("$search-$strategy (see $OUT/$search-$strategy.log)")
}

for s in keyword semantic hybrid-rrf; do run catalog "$s"; done
for s in exact hnsw; do run nearest "$s"; done
for s in similarity-desc l2-distance distance-asc; do run shape "$s"; done
for s in ivf-early ivf; do run ivf "$s"; done
for s in hnsw-only filter-index; do run filtered "$s"; done
for s in binary-only binary-rerank; do run compact "$s"; done
for s in threshold-in-where materialized-cte; do run duplicates "$s"; done
for s in qdrant-unindexed-filter qdrant-payload-index; do run qdrant "$s"; done

if (( ${#missing[@]} )); then
  printf 'k6 produced no summary for: %s\n' "${missing[@]}" >&2
  exit 1
fi

python3 - "$OUT" <<'PY'
import json, pathlib, sys
out = pathlib.Path(sys.argv[1])
print(f"{'run':40} {'req/s':>8} {'p50 ms':>8} {'p99 ms':>8} {'failed':>7}")
for f in sorted(out.glob('*.json')):
    m = json.loads(f.read_text())['metrics']
    d = next(v for k, v in m.items() if k.startswith('http_req_duration{name:'))
    failed = m.get('checks', {}).get('fails', 0)
    print(f"{f.stem:40} {m['http_reqs']['rate']:8.1f} {d['med']:8.1f} {d['p(99)']:8.1f} {failed:7}")
PY

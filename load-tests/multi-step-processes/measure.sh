#!/usr/bin/env bash
# Normal load runs, every strategy: one warm-up run, then RUNS measured runs.
#
#   ./gradlew :engineering-patterns:multi-step-processes:bootRun      # in another terminal
#   load-tests/multi-step-processes/measure.sh                         # all strategies
#   load-tests/multi-step-processes/measure.sh saga temporal           # some
#
# Writes one JSON per run to results/, then prints the median of each number as a
# Markdown table (summarise.py).
set -euo pipefail
cd "$(dirname "$0")"

BASE_URL=${BASE_URL:-http://localhost:8080}
ORDERS=${ORDERS:-1000}
VUS=${VUS:-50}
RUNS=${RUNS:-3}
WARMUP=${WARMUP:-200}
OUT=${OUT:-results}
mkdir -p "$OUT"

strategies=("$@")
if [ ${#strategies[@]} -eq 0 ]; then
  strategies=(naive idempotent saga choreography choreography-cdc temporal dbos)
fi

for strategy in "${strategies[@]}"; do
  echo "== $strategy: warm-up ($WARMUP orders)"
  k6 run -q -e BASE_URL="$BASE_URL" -e STRATEGY="$strategy" -e ORDERS="$WARMUP" -e VUS="$VUS" place-orders.js
  for run in $(seq 1 "$RUNS"); do
    echo "== $strategy: run $run ($ORDERS orders, $VUS VUs)"
    k6 run -q -e BASE_URL="$BASE_URL" -e STRATEGY="$strategy" -e ORDERS="$ORDERS" -e VUS="$VUS" \
      -e SUMMARY="$OUT/$strategy-$run.json" place-orders.js
  done
done

python3 summarise.py "$OUT" "${strategies[@]}"

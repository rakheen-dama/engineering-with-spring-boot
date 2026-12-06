#!/usr/bin/env bash
# Chaos run for one strategy: start the app, place ORDERS orders, kill -9 the JVM once
# about half of them exist, start it again, let k6 finish, give recovery time to settle,
# then print GET /audit for this run's SKU.
#
#   load-tests/multi-step-processes/chaos.sh saga
#
# The app must NOT already be running: this script starts and kills it (bootRun, compose).
set -euo pipefail
cd "$(dirname "$0")/../.."

STRATEGY=${1:?usage: chaos.sh <strategy>}
ORDERS=${ORDERS:-5000}
VUS=${VUS:-50}
SETTLE_SECONDS=${SETTLE_SECONDS:-180}
BASE_URL=http://localhost:8080
SKU="chaos-$STRATEGY-$(date +%s)"
OUT=load-tests/multi-step-processes/results
LOG="$OUT/chaos-$STRATEGY-app.log"
mkdir -p "$OUT"

start_app() {
  ./gradlew -q :engineering-patterns:multi-step-processes:bootRun >> "$LOG" 2>&1 &
  until curl -fs "$BASE_URL/actuator/health" > /dev/null; do sleep 1; done
}
orders_so_far() {
  curl -fs "$BASE_URL/audit?sku=$SKU" | python3 -c 'import json,sys; r=json.load(sys.stdin); print(r[0]["orders"] if r else 0)' 2>/dev/null || echo 0
}

: > "$LOG"
echo "== $STRATEGY: starting the app"
start_app

echo "== $STRATEGY: placing $ORDERS orders (sku $SKU)"
k6 run -q -e STRATEGY="$STRATEGY" -e ORDERS="$ORDERS" -e VUS="$VUS" -e SKU="$SKU" -e WAIT_SECONDS=240 \
  -e SUMMARY="$OUT/chaos-$STRATEGY.json" load-tests/multi-step-processes/place-orders.js > "$OUT/chaos-$STRATEGY-k6.log" 2>&1 &
K6=$!

until [ "$(orders_so_far)" -ge $((ORDERS / 2)) ] || ! kill -0 $K6 2>/dev/null; do sleep 0.5; done
echo "== $STRATEGY: kill -9 at $(orders_so_far) orders"
pkill -9 -f MultiStepApplication
sleep 2
echo "== $STRATEGY: restarting"
start_app

wait $K6 || true
echo "== $STRATEGY: k6 done: $(tail -1 "$OUT/chaos-$STRATEGY-k6.log")"

echo "== $STRATEGY: settling (up to ${SETTLE_SECONDS}s)"
deadline=$(( $(date +%s) + SETTLE_SECONDS ))
while [ "$(date +%s)" -lt $deadline ]; do
  unfinished=$(curl -fs "$BASE_URL/audit?sku=$SKU" | python3 -c 'import json,sys; print(json.load(sys.stdin)[0]["unfinished"])')
  [ "$unfinished" -eq 0 ] && break
  sleep 5
done
curl -fs "$BASE_URL/audit?sku=$SKU" | tee "$OUT/chaos-$STRATEGY-audit.json"
echo

pkill -f MultiStepApplication || true
while pgrep -f MultiStepApplication > /dev/null; do sleep 1; done

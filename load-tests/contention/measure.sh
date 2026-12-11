#!/usr/bin/env bash
# One hot event, swept over concurrency: how much does each correct strategy pay to sell seats on one row?
#
# Every run creates a fresh event with capacity = BUYERS, so every request books a seat and nothing is
# answered "sold out" early. Distinct buyers, so the per-customer limit (episode 6) never bites: the
# limit-* rows show what enforcing the limit costs, not the limit itself.
#
# Reports, per strategy and VUs: successful bookings/s, p99, the ratio to conditional-write at the same VUs,
# and retries per successful booking (read from /actuator/metrics/contention.retries before and after each run).
# Retries depend less on the machine than bookings/s and p99 do, but they still depend on how transactions
# overlap in time (and on the retrier's millisecond back-off): report them with the setup.
#
#   ./gradlew :engineering-patterns:contention:bootRun     # in another terminal
#   load-tests/contention/measure.sh
#   VUS="1 20 200" BUYERS=5000 load-tests/contention/measure.sh
#
# Note the hardware and the Hikari pool size (application.yaml) in the module README next to the numbers.
set -euo pipefail
cd "$(dirname "$0")"

BASE_URL=${BASE_URL:-http://localhost:8080}
VUS_LIST=${VUS:-"1 5 20 50 200"}
BUYERS=${BUYERS:-2000}
STRATEGIES=${STRATEGIES:-"conditional-write for-update optimistic queue limit-customer-counter limit-serializable"}
OUT=${OUT:-results}

curl -sf "$BASE_URL/actuator/health" > /dev/null || { echo "The app isn't answering on $BASE_URL; start bootRun first." >&2; exit 1; }
mkdir -p "$OUT"
rm -f "$OUT"/*.json "$OUT"/*.log "$OUT"/*.retries

retries() { # strategy -> retries counted so far. 0 only when the meter doesn't exist yet (404); any other
            # failure stops the sweep rather than feeding a made-up count into the delta.
  local body status
  body=$(mktemp)
  status=$(curl -s -o "$body" -w '%{http_code}' "$BASE_URL/actuator/metrics/contention.retries?tag=strategy:$1") || status=000
  case "$status" in
    200) jq -e '.measurements[] | select(.statistic == "COUNT") | .value' "$body" \
           || { echo "unreadable contention.retries for $1" >&2; rm -f "$body"; exit 1; } ;;
    404) echo 0 ;;
    *) echo "reading contention.retries for $1 failed (HTTP $status)" >&2; rm -f "$body"; exit 1 ;;
  esac
  rm -f "$body"
}

for vus in $VUS_LIST; do
  for strategy in $STRATEGIES; do
    name="$strategy-vus$vus"
    echo "== $name"
    before=$(retries "$strategy")
    k6 run -q -e STRATEGY="$strategy" -e VUS="$vus" -e BUYERS="$BUYERS" -e CAPACITY="$BUYERS" -e BASE_URL="$BASE_URL" \
      --summary-export "$OUT/$name.json" book-tickets.js > "$OUT/$name.log" 2>&1 || true
    after=$(retries "$strategy")
    echo "$before $after" > "$OUT/$name.retries"
  done
done

python3 - "$OUT" "$VUS_LIST" "$STRATEGIES" <<'PY'
import json, pathlib, sys
out, vus_list, strategies = pathlib.Path(sys.argv[1]), sys.argv[2].split(), sys.argv[3].split()

def row(strategy, vus):
    name = f"{strategy}-vus{vus}"
    m = json.loads((out / f"{name}.json").read_text())['metrics']
    before, after = map(float, (out / f"{name}.retries").read_text().split())
    booked = m.get('bookings_created', {}).get('count', 0)
    duration = m['http_req_duration{name:book}']
    # successful bookings/s: iterations/s over the run, scaled by the share of attempts that booked
    iterations = m['iterations']
    return dict(rate=iterations['rate'] * booked / iterations['count'], p99=duration['p(99)'], booked=booked,
                errors=m.get('bookings_errored', {}).get('count', 0),
                retries=(after - before) / booked if booked else float('nan'))

print(f"{'strategy':24} {'VUs':>4} {'booked':>7} {'errors':>6} {'booked/s':>8} {'vs cond-write':>13} {'p99 ms':>8} {'retries/booking':>16}")
for vus in vus_list:
    base = row('conditional-write', vus)['rate'] if 'conditional-write' in strategies else None
    for strategy in strategies:
        r = row(strategy, vus)
        ratio = f"{r['rate'] / base:.2f}x" if base else '-'
        print(f"{strategy:24} {vus:>4} {r['booked']:7.0f} {r['errors']:6.0f} {r['rate']:8.1f} {ratio:>13} {r['p99']:8.1f} {r['retries']:16.2f}")
PY

#!/usr/bin/env bash
# Steady load against each strategy, plus what Postgres says it cost: WAL bytes and row writes
# per event, read from the compose Postgres before and after each run.
#
#   ./gradlew :engineering-patterns:scaling-writes:bootRun     # in another terminal
#   load-tests/scaling-writes/measure.sh                        # every engagement strategy
#   RATE=2000 load-tests/scaling-writes/measure.sh batch-log    # some, at another rate
#
# Note the hardware in the README next to the numbers.
set -euo pipefail
cd "$(dirname "$0")"

RATE=${RATE:-1000}
DURATION=${DURATION:-30s}
OUT=${OUT:-results}
mkdir -p "$OUT"

psql() { docker compose -f ../../compose.yaml exec -T postgres psql -U ewsb -d ewsb -Atc "$1"; }
stats() {
  psql "SELECT pg_wal_lsn_diff(pg_current_wal_lsn(), '0/0')::bigint || ' ' ||
               coalesce(sum(n_tup_upd + n_tup_ins), 0)::bigint FROM pg_stat_user_tables"
}

strategies=("$@")
if [ ${#strategies[@]} -eq 0 ]; then strategies=(naive split async-commit queued batch-memory batch-log shed hot-split); fi

for strategy in "${strategies[@]}"; do
  echo "== $strategy ($RATE events/s for $DURATION)"
  read -r wal0 rows0 <<<"$(stats)"
  k6 run -q -e STRATEGY="$strategy" -e RATE="$RATE" -e DURATION="$DURATION" \
    --summary-export "$OUT/$strategy.json" likes.js
  sleep 12   # idle backends publish their table statistics after ~10 s
  read -r wal1 rows1 <<<"$(stats)"
  events=$(python3 -c "import json;m=json.load(open('$OUT/$strategy.json'))['metrics'];print(int(m['likes_accepted']['count']+m['views_accepted']['count']))")
  echo "{\"events\": $events, \"wal\": $((wal1 - wal0)), \"rows\": $((rows1 - rows0))}" > "$OUT/$strategy.cost.json"
done

# WAL and row writes include the posts k6 creates in setup: compare strategies at the same RATE and DURATION.
python3 summarise.py "$OUT" "${strategies[@]}"

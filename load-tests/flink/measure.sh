#!/usr/bin/env bash
# Runs the ingest script against one Flink job per strategy, each on a fresh topic, then takes a
# checkpoint and keeps what Flink reports about the job (GET /jobs/{id}) under results/.
#
#   ./gradlew :key-technologies:flink:bootRun      # in another terminal
#   load-tests/flink/measure.sh
#   DURATION=60s RATE=80 load-tests/flink/measure.sh
#
# Note the hardware in the module README next to the numbers.
set -euo pipefail
cd "$(dirname "$0")"

BASE=${BASE_URL:-http://localhost:8080}
DURATION=${DURATION:-30s}
OUT=${OUT:-results}
[[ "$DURATION" =~ ^([0-9]+(ms|s|m|h))+$ ]] || { echo "DURATION must look like 30s, 2m, 1h or 1m30s, not '$DURATION'" >&2; exit 1; }
mkdir -p "$OUT"
rm -f "$OUT"/*.json "$OUT"/*.log

run() { # strategy [k6 -e options...]
  local strategy=$1; shift
  local topic="measure-$strategy-$(date +%s)"
  echo "== $strategy"
  local job
  job=$(curl -fsS -X POST "$BASE/jobs?strategy=$strategy&topic=$topic" | python3 -c 'import json,sys; print(json.load(sys.stdin)["jobId"])')
  # Whatever happens from here (k6 fails, Ctrl-C), don't leave the job running in the app.
  trap 'curl -fsS -X DELETE "$BASE/jobs/'"$job"'" > /dev/null || true' EXIT
  k6 run -q -e TOPIC="$topic" -e DURATION="$DURATION" "$@" --summary-export "$OUT/$strategy-k6.json" ingest.js > "$OUT/$strategy.log" 2>&1
  # Wait (up to 60 s) until Flink's source has emitted every click k6 sent, then checkpoint.
  local sent
  sent=$(python3 -c 'import json,sys; print(int(json.load(open(sys.argv[1]))["metrics"]["clicks_sent"]["count"]))' "$OUT/$strategy-k6.json")
  local read=0
  for _ in $(seq 120); do
    read=$(curl -fsS "$BASE/jobs/$job" | python3 -c 'import json,sys; print(next(v for v in json.load(sys.stdin)["vertices"] if v["name"].startswith("Source"))["metrics"]["write-records"])')
    [[ "$read" -ge "$sent" ]] && break
    sleep 0.5
  done
  if [[ "$read" -lt "$sent" ]]; then
    echo "$strategy: Flink read $read of $sent clicks within 60 s; not publishing this run" >&2
    exit 1
  fi
  # Checkpoint, then wait until the report's latest completed checkpoint is that one (stats are cached).
  local checkpoint
  checkpoint=$(curl -fsS -X POST "$BASE/jobs/$job/checkpoint" | python3 -c 'import json,sys; print(json.load(sys.stdin)["checkpointId"])')
  for _ in $(seq 40); do
    curl -fsS "$BASE/jobs/$job" > "$OUT/$strategy-flink.json"
    python3 -c 'import json,sys; c=json.load(open(sys.argv[1]))["checkpoints"]["latest"]["completed"]; sys.exit(0 if c and c["id"] >= int(sys.argv[2]) else 1)' \
      "$OUT/$strategy-flink.json" "$checkpoint" && break
    sleep 0.25
  done
  curl -fsS -X DELETE "$BASE/jobs/$job" > /dev/null
  trap - EXIT
}

run tumbling
run process-window
run aggregate
run dedup-forever -e DUPLICATE=0.1
run dedup-expiring -e DUPLICATE=0.1
run hot-key -e HOT=0.9
run salted -e HOT=0.9
run kafka-2pc

python3 - "$OUT" "$DURATION" <<'PY'
import json, pathlib, re, sys
out = pathlib.Path(sys.argv[1])
unit = {'ms': 0.001, 's': 1, 'm': 60, 'h': 3600}
seconds = sum(int(n) * unit[u] for n, u in re.findall(r'(\d+)(ms|s|m|h)', sys.argv[2]))
print(f"{'strategy':16} {'clicks/s':>9} {'p99 ms':>7} {'source rec':>11} {'job state KB':>12} {'ckpt KB':>8} {'ckpt ms':>8}  busiest subtask")
for k6 in sorted(out.glob('*-k6.json')):
    name = k6.name[:-len('-k6.json')]
    m = json.loads(k6.read_text())['metrics']
    flink = json.loads((out / f'{name}-flink.json').read_text())
    source = next(v for v in flink['vertices'] if v['name'].startswith('Source'))
    done = flink['checkpoints']['latest']['completed'] or {}
    window = next((v for k, v in flink['recordsInPerSubtask'].items() if 'count per' in k or 'dedup' in k), [])
    busiest = f"{max(window) / sum(window):.0%} of {sum(window)}" if window and sum(window) else ''
    print(f"{name:16} {m['clicks_sent']['count'] / seconds:9.0f} {m['http_req_duration']['p(99)']:7.1f} "
          f"{source['metrics']['write-records']:11d} {done.get('state_size', 0) / 1024:12.0f} "
          f"{done.get('checkpointed_size', 0) / 1024:8.0f} {done.get('end_to_end_duration', 0):8d}  {busiest}")
PY

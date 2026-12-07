#!/usr/bin/env bash
# Runs a scenario against each strategy and reads what Redis and Postgres saw.
#
#   ./gradlew :engineering-patterns:long-running-tasks:bootRun        # in another terminal
#   load-tests/long-running-tasks/measure.sh exports sync queued      # episodes 1-2
#   load-tests/long-running-tasks/measure.sh burst idempotent bounded buffered   # episodes 6, 8
#   load-tests/long-running-tasks/measure.sh mixed bounded split-queues          # episode 7
#
# `burst` lets the compose Redis grow only HEADROOM bytes (default 16 KB, about 4,500 queued
# ids) past what it uses now, and lifts the limit afterwards. Each run uses a fresh account id,
# so its jobs can be told apart, and waits (unmeasured) for its backlog to clear before the
# next run starts. Note the hardware in the README next to the numbers.
set -euo pipefail
cd "$(dirname "$0")"

scenario=${1:?usage: measure.sh exports|burst|mixed <strategy>...}
shift
BASE_URL=${BASE_URL:-http://localhost:8080}
OUT=${OUT:-results}
mkdir -p "$OUT"

psql() { docker compose -f ../../compose.yaml exec -T postgres psql -U ewsb -d ewsb -Atc "$1"; }
redis() { docker compose -f ../../compose.yaml exec -T redis redis-cli "$@" | tr -d '\r'; }
oom_errors() { redis info errorstats | sed -n 's/^errorstat_OOM:count=\([0-9]*\).*/\1/p' | grep . || echo 0; }
used_memory() { redis info memory | sed -n 's/^used_memory:\([0-9]*\)/\1/p'; }
# Jobs of this account not finished yet (PENDING or PROCESSING).
unfinished() { psql "SELECT count(*) FROM long_running_tasks.export_jobs
                      WHERE account_id = $1 AND status IN ('PENDING', 'PROCESSING')"; }

# Wait until the account has no unfinished jobs. Gives up after $2 seconds, or once the count
# has not moved for 30 s (a stuck queue). Prints the seconds it waited and the jobs left.
# Fails if the jobs cannot be counted (Postgres unreachable).
drain() {
  local account=$1 limit=$2 start last same=0 left
  start=$(date +%s); last=-1
  while :; do
    left=$(unfinished "$account") || return 1
    [[ "$left" =~ ^[0-9]+$ ]] || return 1
    [ "$left" = 0 ] && break
    if [ "$left" = "$last" ]; then same=$((same + 1)); else same=0; last=$left; fi
    [ "$same" -ge 30 ] && break
    [ $(( $(date +%s) - start )) -ge "$limit" ] && break
    sleep 1
  done
  echo "$(( $(date +%s) - start - (left == 0 ? 0 : same) )) $left"
}

sampler=""
incomplete=()
cleanup() {
  if [ -n "$sampler" ]; then kill "$sampler" 2>/dev/null || true; wait "$sampler" 2>/dev/null || true; fi
  redis config set maxmemory 0 >/dev/null
}
trap cleanup EXIT

for strategy in "$@"; do
  account=$(( $(date +%s) % 100000000 ))
  echo "== $scenario / $strategy (account $account)"
  case "$scenario" in
    exports)
      k6 run -q -e STRATEGY="$strategy" -e ACCOUNT="$account" ${DURATION:+-e DURATION="$DURATION"} \
        --summary-export "$OUT/exports-$strategy.json" exports.js
      ;;
    burst)
      redis config set maxmemory 0 >/dev/null   # the first CONFIG SET allocates a little: do it before measuring
      redis config set maxmemory $(( $(used_memory) + ${HEADROOM:-16384} )) >/dev/null
      oom0=$(oom_errors)
      ( while true; do used_memory; sleep 0.5; done ) > "$OUT/burst-$strategy.memory" &
      sampler=$!
      k6 run -q -e STRATEGY="$strategy" -e ACCOUNT="$account" ${DURATION:+-e DURATION="$DURATION"} \
        --summary-export "$OUT/burst-$strategy.json" burst.js
      drain_out=$(drain "$account" 900)   # a failed count ends the script here (set -e)
      read -r drained left <<<"$drain_out"
      kill "$sampler"; wait "$sampler" 2>/dev/null || true; sampler=""
      [ "$left" = 0 ] || incomplete+=("burst/$strategy: $left jobs never finished")
      echo "{\"complete\": $([ "$left" = 0 ] && echo true || echo false), \"seconds_to_drain_after_k6\": $drained, \"jobs_left\": $left, \"redis_peak_bytes\": $(sort -n "$OUT/burst-$strategy.memory" | tail -1), \"redis_baseline_bytes\": $(head -1 "$OUT/burst-$strategy.memory"), \"oom_errors\": $(( $(oom_errors) - oom0 ))}" \
        | tee "$OUT/burst-$strategy.redis.json"
      redis config set maxmemory 0 >/dev/null
      ;;
    mixed)
      k6 run -q -e STRATEGY="$strategy" -e ACCOUNT="$account" ${DURATION:+-e DURATION="$DURATION"} mixed.js
      drain_out=$(drain "$account" 900)
      read -r _ left <<<"$drain_out"
      if [ "$left" != 0 ]; then
        incomplete+=("mixed/$strategy: $left jobs never finished")
        echo "INCOMPLETE: $left jobs never finished; not publishing waits" | tee "$OUT/mixed-$strategy.txt"
      else
        psql "SELECT 'short-export wait p50/p99/max ms: ' ||
                     round(percentile_cont(0.5) WITHIN GROUP (ORDER BY ms)) || ' / ' ||
                     round(percentile_cont(0.99) WITHIN GROUP (ORDER BY ms)) || ' / ' || round(max(ms))
                FROM (SELECT extract(epoch FROM completed_at - created_at) * 1000 AS ms
                        FROM long_running_tasks.export_jobs
                       WHERE account_id = $account AND pages = 1 AND status = 'COMPLETED') t" \
          | tee "$OUT/mixed-$strategy.txt"
      fi
      ;;
    *) echo "unknown scenario $scenario"; exit 1 ;;
  esac
  # Unmeasured: let this run's leftovers finish so the next run starts on an idle machine.
  drain_out=$(drain "$account" 1200)
  read -r _ left <<<"$drain_out"
  if [ "$left" != 0 ]; then
    incomplete+=("$scenario/$strategy: $left jobs still unfinished, later runs would share the machine")
    break
  fi
done

if [ ${#incomplete[@]} -gt 0 ]; then
  printf 'MEASUREMENT INCOMPLETE: %s\n' "${incomplete[@]}" >&2
  exit 1
fi

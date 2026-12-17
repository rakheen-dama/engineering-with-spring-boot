#!/usr/bin/env bash
# Measures the top-K design (system-designs/top-k) and prints Markdown tables (measure.py):
#   1. writes: k6 players at 1,000 / 4,000 / 16,000 views/s (batches of 100), Zipf s = 0.8 and 1.2 over 10,000
#      videos, per-view vs batched ingest (episode 4): views taken, rows Postgres wrote per view, WAL bytes per
#      view, and counter-service's consumer lag when the run ends
#   2. reads: k6 readers of the all-time top 10, 8 / 64 / 256 virtual users, on-demand vs cache-aside vs
#      precomputed (episode 2), each run from a new topk-service and an empty cache: errors and p99 of a 5 s warm-up
#      (every reader connecting at once), then requests/s, p50, p99, errors, and shard transactions beyond idle
#   3. queries: rows read and time for a month's top 10 (EXPLAIN ANALYZE) over 10,000 / 50,000 / 200,000 videos,
#      hour rows vs rollups vs continuous aggregates (episodes 8 and 8b), in a scratch database
#   4. sketch: Redis's Count-Min Sketch over 200,000 Zipf views of 50,000 videos, error 1% / 0.1% / 0.01%
#      (episode 10): width x depth, bytes, recall of the true top 10, largest overestimate against error x views
#
# Needs the whole system in compose, with its images built:
#   ./gradlew -p system-designs/top-k bootBuildImage
#   docker compose -f system-designs/top-k/compose.yaml --profile app up -d
#   load-tests/top-k/measure.sh                # all four (about 25 minutes)
#   load-tests/top-k/measure.sh writes sketch  # some: writes | reads | queries | sketch
#
# It recreates counter-service and topk-service with each run's options (COUNTER_*, TOPK_* in compose.yaml) and
# leaves the defaults behind. Postgres and counter-service run on one CPU each (compose.yaml). Note the hardware in
# the README next to the numbers.
set -euo pipefail
cd "$(dirname "$0")"
RUN="${OUT:-results}/$(date +%Y%m%d-%H%M%S)"
mkdir -p "$RUN"
echo "k6 summaries: $RUN"
# A per-view sweep drains for minutes with nobody at the keyboard: keep the Mac (and so the Docker VM) awake. A sleep
# mid-drain once stopped counter-service for 13 minutes and looked like slow throughput.
if command -v caffeinate >/dev/null; then
  caffeinate -i python3 measure.py "$RUN" "$@"
else
  python3 measure.py "$RUN" "$@"
fi

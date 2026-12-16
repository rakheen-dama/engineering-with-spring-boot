#!/usr/bin/env bash
# Measures the read path of the news aggregator (episodes 2, 3 and 8) and prints tables (measure.py):
#   1. depth: rows Postgres reads for page 1, 10, 100, 250 of a 5,000-article region, offset vs keyset (EXPLAIN)
#   2. reads: k6 readers scrolling three pages, swept over 1/8/32/64 virtual users, for each read configuration
#      (Postgres with offset or keyset, TTL cache of 30 min or 5 s, precomputed feed read from the primary, the
#      replicas, or the replicas behind a 1 s near-cache):
#      requests/s, p50, p99, errors, Postgres queries, Redis reads per node
#
# Needs the whole system in compose, with its images built:
#   ./gradlew -p system-designs/news-aggregator bootBuildImage
#   PUBLISHERS_DEMO_ENABLED=false docker compose -f system-designs/news-aggregator/compose.yaml --profile app up -d
#   load-tests/news-aggregator/measure.sh            # both (about 25 minutes)
#   load-tests/news-aggregator/measure.sh depth      # one: depth | reads
#   ONLY=ttl load-tests/news-aggregator/measure.sh reads   # only the configurations whose name contains "ttl"
#
# With the demo publishers off, nothing but the measurement touches the feed database, so its transaction count is
# the feed's query count. It recreates feed-service with each run's options (FEED_* in compose.yaml) and leaves the
# defaults behind. feed-service runs on one CPU (compose.yaml). Note the hardware in the README next to the numbers.
set -euo pipefail
cd "$(dirname "$0")"
RUN="${OUT:-results}/$(date +%Y%m%d-%H%M%S)"
mkdir -p "$RUN"
echo "k6 summaries and logs: $RUN"
python3 measure.py "$RUN" "$@"

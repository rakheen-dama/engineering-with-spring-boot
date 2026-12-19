#!/usr/bin/env bash
# Measures the Strava design (system-designs/strava) and prints Markdown tables:
#   1. sweeps: counts and simulated times, no load (the system-tests' `measure` task, Testcontainers): points lost,
#              bytes per point, shares per shard, live traffic, playback delays, leaderboard reads
#   2. saves:  k6 phones saving half-hour runs, 4 / 16 / 64 at a time, a request per point vs one upload (episode 4):
#              runs saved per second with activity-service on one CPU
#   3. live:   k6 friends polling a run of 100 / 1,000 / 4,000 points, full-route vs since-cursor (episode 8)
#   4. boards: k6 readers of the all-time top 10 over 1,000 / 20,000 / 100,000 activities, query vs sorted-set
#              (episode 11), Postgres on one CPU
#
# 2-4 need the whole system in compose, with its images built:
#   ./gradlew -p system-designs/strava bootBuildImage
#   docker compose -f system-designs/strava/compose.yaml --profile app up -d
#   load-tests/strava/measure.sh                   # everything (about 15 minutes)
#   load-tests/strava/measure.sh saves boards      # some: sweeps | saves | live | boards
#
# It recreates live-service and leaderboard-service with each run's options (compose.yaml) and leaves the defaults
# behind, along with its activities: `docker compose ... down -v` afterwards. Note the hardware in the README.
set -euo pipefail
cd "$(dirname "$0")"
RUN="${OUT:-results}/$(date +%Y%m%d-%H%M%S)"
mkdir -p "$RUN"
echo "k6 summaries: $RUN"
python3 measure.py "$RUN" "$@"

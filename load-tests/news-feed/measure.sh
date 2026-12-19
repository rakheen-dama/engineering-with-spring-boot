#!/usr/bin/env bash
# Measures the news feed design (system-designs/news-feed) and prints Markdown tables:
#   1. sweeps: counts, no load (the system-tests' `measure` task, Testcontainers): what a page costs by accounts
#              followed, what a post costs by followers, and where to put the celebrity threshold
#   2. pages:  k6 readers who follow 10 or 1,000 accounts, 1 / 4 / 16 at a time, on-read vs precomputed
#              (episode 3), feed-api on one CPU
#   3. viral:  k6 readers of feeds with the same post on top, none / sharded / redundant (episode 10): reads per
#              cache node, and reads that reach DynamoDB
#
# 2 and 3 need the whole system in compose, with its images built:
#   ./gradlew -p system-designs/news-feed bootBuildImage
#   docker compose -f system-designs/news-feed/compose.yaml --profile app up -d
#   load-tests/news-feed/measure.sh                   # everything
#   load-tests/news-feed/measure.sh pages viral       # some: sweeps | pages | viral
#
# It recreates services with each run's options (compose.yaml) and leaves the defaults behind, along with its accounts:
# `docker compose ... down` afterwards. Run it on an otherwise idle machine, and note the hardware in the README.
set -euo pipefail
cd "$(dirname "$0")"
RUN="${OUT:-results}/$(date +%Y%m%d-%H%M%S)"
mkdir -p "$RUN"
echo "k6 summaries: $RUN"
python3 measure.py "$RUN" "$@"

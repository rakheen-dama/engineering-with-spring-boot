#!/usr/bin/env bash
# Measures the job scheduler (system-designs/job-scheduler) and prints Markdown tables:
#   1. sweeps: counts, no load (the system-tests' `measure` task, Testcontainers): what it costs to poll often, write
#              units on the busiest partition key by shards, messages per run by watchers
#   2. burst:  k6 creates 200 / 1,000 / 4,000 jobs that are all due at the same moment, with 16 and 64 slots and a task of
#              50 ms: how many start within two seconds? And 4,000 with a window of a minute (episode 12b)
#
# 2 needs the whole system in compose, with its images built:
#   ./gradlew -p system-designs/job-scheduler bootBuildImage
#   TRACE_SAMPLING=0.01 docker compose -f system-designs/job-scheduler/compose.yaml --profile app up -d
#   load-tests/job-scheduler/measure.sh               # everything
#   load-tests/job-scheduler/measure.sh burst         # one: sweeps | burst
#
# It recreates worker-service with each number of slots and leaves the default behind, along with its jobs:
# `docker compose ... down` afterwards. Run it on an otherwise idle machine, and note the hardware in the README.
set -euo pipefail
cd "$(dirname "$0")"
if [[ "${1:-sweeps}" == sweeps ]]; then
  (cd ../.. && ./gradlew -q :system-designs:job-scheduler:system-tests:measure > /dev/null)
  tail -n +1 ../../system-designs/job-scheduler/system-tests/build/measurements/*.md
fi
if [[ "${1:-burst}" == burst ]]; then
  python3 burst.py
fi

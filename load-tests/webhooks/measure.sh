#!/usr/bin/env bash
# Sweeps the webhook system's delivery options under load and prints one table per sweep (measure.py):
#   1. slow endpoints: 0/1/3 of 10 endpoints hold every request until the 2 s timeout, inline vs staged pipeline
#   2. an outage: one endpoint answers 503 for 10 s / 30 s, retry and breaker options
#   3. fan-out width: 1/10/50 healthy endpoints per event
#
# Needs the whole system in compose, with its images built:
#   ./gradlew -p system-designs/webhooks bootBuildImage
#   docker compose -f system-designs/webhooks/compose.yaml --profile app up -d
#   load-tests/webhooks/measure.sh                 # all three sweeps (about 15 minutes)
#   load-tests/webhooks/measure.sh slow            # one sweep: slow | outage | fanout
#
# It recreates delivery-service with each run's options (DELIVERY_* in compose.yaml) and leaves the defaults
# behind. Delivery-service runs on one CPU (compose.yaml). Note the hardware in the README next to the numbers.
set -euo pipefail
cd "$(dirname "$0")"
OUT=${OUT:-results}
rm -rf "$OUT" && mkdir -p "$OUT"
python3 measure.py "$OUT" "$@"

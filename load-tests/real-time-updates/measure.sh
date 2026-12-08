#!/usr/bin/env bash
# Measures each transport against a running app and saves the table under results/.
#
#   ./gradlew :engineering-patterns:real-time-updates:bootRun      # in another terminal
#   load-tests/real-time-updates/measure.sh                         # defaults below
#   load-tests/real-time-updates/measure.sh clients=200 strategies=sse,websocket
#
# A Java driver, not k6: k6 cannot read Server-Sent Events without a custom build (xk6-sse),
# and one driver measures every transport with the same clients and the same clock. The driver
# lives in the module's test sources (measure/Measure.java). Note the hardware next to the numbers.
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p results
out="results/$(date +%Y%m%d-%H%M%S).md"
args="clients=1000 rate=10 active=30 idle=30 $*"
../../gradlew -q -p ../.. :engineering-patterns:real-time-updates:measure -Pargs="$args" | tee "$out"
echo "saved $out"

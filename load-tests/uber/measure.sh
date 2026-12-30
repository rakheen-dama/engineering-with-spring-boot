#!/usr/bin/env bash
# Uber's measurements. Three parts, each on its own (about a minute per line of a table):
#
#   load-tests/uber/measure.sh sweeps                 counts and simulated time, in Testcontainers (no compose)
#   load-tests/uber/measure.sh surge <option> <rides> one burst; option: after-match | after-start
#   load-tests/uber/measure.sh pings <store> <rate>   15 s of pings; store: table | gist-batched | redis-geo
#
# The last two need the images (./gradlew -p system-designs/uber bootBuildImage) and start the compose project
# themselves with the option's settings. `measure.sh down` stops it and deletes its volumes.
set -euo pipefail
cd "$(dirname "$0")/../.."
compose() { docker compose -f system-designs/uber/compose.yaml --profile app "$@"; }
export TRACE_SAMPLING=0.01

up() {
  compose up -d --wait >/dev/null 2>&1 || compose up -d >/dev/null
  for _ in $(seq 60); do
    curl -fs -o /dev/null -X POST localhost:8200/v1/drivers/location -H 'X-User-Id: warm-up' \
      -H 'Content-Type: application/json' -d '{"session":"s","seq":1,"lat":0,"lng":0}' \
      && curl -fs -o /dev/null -X POST localhost:8200/v1/fares -H 'X-User-Id: warm-up' \
      -H 'Content-Type: application/json' -d '{"pickup":{"lat":0,"lng":0},"destination":{"lat":0,"lng":0.1}}' && return
    sleep 1
  done
  echo "the system did not come up" >&2; exit 1
}

wal() { compose exec -T postgres psql -U postgres -tAc "SELECT pg_wal_lsn_diff(pg_current_wal_lsn(), '0/0')::bigint"; }

case "${1:-}" in
  sweeps)
    ./gradlew :system-designs:uber:system-tests:measure
    cat system-designs/uber/system-tests/build/measurements/*.md ;;
  surge)
    case "$2" in
      after-match) export MATCHING_INTAKE=commit-after-match MATCHING_ENGINE=thread MATCHING_ASSIGNMENT=greedy ;;
      after-start) export MATCHING_INTAKE=commit-after-start MATCHING_ENGINE=workflow ;;
      *) echo "after-match or after-start" >&2; exit 2 ;;
    esac
    up
    k6 run --quiet -e RIDES=30 -e SILENT=0 load-tests/uber/surge.js >/dev/null      # JVMs that have just started
    k6 run --quiet -e RIDES="$3" -e SILENT="${4:-20}" load-tests/uber/surge.js ;;
  pings)
    export LOCATION_STORE="$2"
    up
    before=$(wal)
    k6 run --quiet -e RATE="$3" load-tests/uber/pings.js
    sleep 6                                          # gist-batched: the last batch
    echo "WAL bytes per ping: $(( ($(wal) - before) / ($3 * 15) ))" ;;
  down) compose down -v ;;
  *) sed -n 2,12p "$0"; exit 2 ;;
esac

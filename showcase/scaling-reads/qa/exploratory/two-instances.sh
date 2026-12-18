#!/usr/bin/env bash
# Adds a second instance and the nginx in front of both (compose.two.yaml) to a running app, or stops them again.
#   two-instances.sh up | down        then: node exploratory/two-instances.mjs
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."
one() { docker compose -p showcase-scaling-reads -f compose.yaml --env-file .env "$@"; }
two() { docker compose -p showcase-scaling-reads -f compose.yaml -f compose.two.yaml --env-file .env "$@"; }
case "${1:-}" in
    up) # After a freeze Postgres counts as unhealthy until its next check, and compose won't start anything behind it.
        for _ in $(seq 60); do
            [ "$(docker inspect -f '{{.State.Health.Status}}' showcase-scaling-reads-postgres-1)" = healthy ] && break
            sleep 1
        done
        two up -d --force-recreate app-2 front      # stopped ones still point to a network `run.sh down` has removed
        two up -d visitors
        for _ in $(seq 120); do
            curl -fs --max-time 2 http://localhost:31152/actuator/health/readiness >/dev/null \
                && curl -fs --max-time 4 http://localhost:31140/api/system/health | grep -q '"status":"UP"' && { echo "both are up: http://localhost:31140"; exit 0; }
            sleep 1
        done
        echo "not up after 2 minutes" >&2; exit 1 ;;
    down) two stop app-2 front; one up -d visitors ;;      # the visitors go straight to the app again; `run.sh reset` removes the two
    *) echo "usage: two-instances.sh up | down"; exit 2 ;;
esac

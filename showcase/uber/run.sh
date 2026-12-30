#!/usr/bin/env bash
# Kerbline, the uber showcase. One command:
#   ./run.sh up [--replace] [--no-build]   build images, start everything, wait until ready, print URLs
#   ./run.sh down | status | logs [service] | reset (also deletes the data)
#   ./run.sh infra                         everything but the five services, for bootRun
# The shared logic is in ../templates/run.sh, which reads the variables below.
# shellcheck disable=SC2034
# shellcheck source-path=SCRIPTDIR

APP_ID=uber
APP_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
IMAGES="gateway ride-service location-service matching-service city"
HEALTH_URL=http://localhost:31100/api/system/health
INFRA="postgres kafka redis-1 redis-2 redis-3 temporal temporal-ui jaeger"       # and temporal-namespace: cmd_infra below
SECRET_VARS="POSTGRES_PASSWORD RIDE_DB_PASSWORD TEMPORAL_DB_PASSWORD LOCATION_REDIS_PASSWORD
 GATEWAY_TO_RIDE_TOKEN GATEWAY_TO_LOCATION_TOKEN GATEWAY_TO_CITY_TOKEN RIDE_TO_LOCATION_TOKEN RIDE_TO_CITY_TOKEN
 MATCHING_TO_RIDE_TOKEN MATCHING_TO_LOCATION_TOKEN MATCHING_TO_CITY_TOKEN"
URLS="Kerbline|http://localhost:31100
API docs|http://localhost:31100/swagger-ui.html
Temporal|http://localhost:31127
Jaeger|http://localhost:31130
Postgres|localhost:31120 (users and passwords in .env)
Kafka|localhost:31122"

# shellcheck source=../templates/run.sh
source "$APP_DIR/../templates/run.sh"

# Under `up` matching-service waits for temporal-namespace to end. Here nobody does, and `--wait` takes a container that ended
# for one that failed: so it is run on its own.
cmd_infra() {
    local services
    read -r -a services <<<"$INFRA"
    compose up -d --wait "${services[@]}"
    compose run --rm --no-deps temporal-namespace
}

showcase_main "$@"

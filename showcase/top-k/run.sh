#!/usr/bin/env bash
# Dueslip, the top-k showcase. One command:
#   ./run.sh up [--replace] [--no-build]   build images, start everything, wait until ready, print URLs
#   ./run.sh down | status | logs [service] | reset (also deletes the data)
#   ./run.sh infra                         everything but the five services, for bootRun
# The shared logic is in ../templates/run.sh, which reads the variables below.
# shellcheck disable=SC2034
# shellcheck source-path=SCRIPTDIR

APP_ID=top-k
APP_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
IMAGES="gateway loan-ingest loan-counter top-titles desks"
HEALTH_URL=http://127.0.0.1:31100/api/system/health
INFRA="postgres kafka redis jaeger"
SECRET_VARS="POSTGRES_PASSWORD COUNTER_DB_PASSWORD DESKS_DB_PASSWORD TITLES_REDIS_PASSWORD DESK_PASS_KEY
 GATEWAY_TO_INGEST_TOKEN GATEWAY_TO_TITLES_TOKEN GATEWAY_TO_DESKS_TOKEN"
URLS="Dueslip|http://localhost:31100
API docs|http://localhost:31100/swagger-ui.html
Jaeger|http://localhost:31130
Postgres|127.0.0.1:31120 (users and passwords in .env)
Redis|127.0.0.1:31121 (user titles)
Kafka|127.0.0.1:31122"

# shellcheck source=../templates/run.sh
source "$APP_DIR/../templates/run.sh"

showcase_main "$@"

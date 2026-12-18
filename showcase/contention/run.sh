#!/usr/bin/env bash
# Frontrow, the contention showcase. One command:
#   ./run.sh up [--replace] [--no-build]   build images, start everything, wait until ready, print the URLs
#   ./run.sh down | status | logs [service] | reset (also deletes the data) | infra (Postgres and Jaeger only)
# The shared logic is in ../templates/run.sh, which reads the variables below.
# shellcheck disable=SC2034
# shellcheck source-path=SCRIPTDIR

APP_ID=contention
APP_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
IMAGES="app crowd"
HEALTH_URL=http://localhost:31100/api/system/health
INFRA="postgres jaeger"
SECRET_VARS="POSTGRES_PASSWORD FRONTROW_DB_PASSWORD"
URLS="UI|http://localhost:31100
API docs|http://localhost:31100/swagger-ui.html
Jaeger|http://localhost:31130
Actuator|http://localhost:31150/actuator/health
Postgres|localhost:31120 (user frontrow, password in .env)"

# shellcheck source=../templates/run.sh
source "$APP_DIR/../templates/run.sh"
showcase_main "$@"

#!/usr/bin/env bash
# Thistlewick, the scaling-reads showcase. One command:
#   ./run.sh up [--replace] [--no-build]   build images, start everything, wait until ready, print the URLs
#   ./run.sh down | status | logs [service] | reset (also deletes the data) | infra (Postgres, Redis and Jaeger only)
# The shared logic is in ../templates/run.sh, which reads the variables below.
# shellcheck disable=SC2034
# shellcheck source-path=SCRIPTDIR

APP_ID=scaling-reads
APP_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
IMAGES="app visitors"
HEALTH_URL=http://localhost:31100/api/system/health
INFRA="postgres redis jaeger"
SECRET_VARS="POSTGRES_PASSWORD THISTLEWICK_DB_PASSWORD REDIS_PASSWORD"
URLS="UI|http://localhost:31100
API docs|http://localhost:31100/swagger-ui.html
Jaeger|http://localhost:31130
Actuator|http://localhost:31150/actuator/health
Postgres|localhost:31120 (user thistlewick, password in .env)
Redis|localhost:31121 (password in .env)"

# shellcheck source=../templates/run.sh
source "$APP_DIR/../templates/run.sh"
showcase_main "$@"

#!/usr/bin/env bash
# Fellmark, the strava showcase. One command:
#   ./run.sh up [--replace] [--no-build]   build images, start everything, wait until ready, print URLs
#   ./run.sh down | status | logs [service] | reset (also deletes the data)
#   ./run.sh infra                         everything but the five services, for bootRun
# The shared logic is in ../templates/run.sh, which reads the variables below.
# shellcheck disable=SC2034
# shellcheck source-path=SCRIPTDIR

APP_ID=strava
APP_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
IMAGES="gateway activity-service live-service leaderboard-service companions"
HEALTH_URL=http://localhost:31100/api/system/health
INFRA="postgres kafka redis rustfs jaeger"       # and storage-setup: cmd_infra below
SECRET_VARS="POSTGRES_PASSWORD ACTIVITY_DB_PASSWORD LEADERBOARD_DB_PASSWORD LIVE_REDIS_PASSWORD LEADERBOARD_REDIS_PASSWORD
 STORAGE_ADMIN_SECRET ACTIVITY_STORAGE_SECRET
 GATEWAY_TO_ACTIVITY_TOKEN GATEWAY_TO_LIVE_TOKEN GATEWAY_TO_LEADERBOARD_TOKEN GATEWAY_TO_COMPANIONS_TOKEN"
URLS="Fellmark|http://localhost:31100
API docs|http://localhost:31100/swagger-ui.html
Jaeger|http://localhost:31130
Postgres|localhost:31120 (users and passwords in .env)
Kafka|localhost:31122"

# shellcheck source=../templates/run.sh
source "$APP_DIR/../templates/run.sh"

# Under `up` activity-service waits for storage-setup to end. Here nobody does, and `--wait` takes a container that ended
# for one that failed: so it is run on its own.
cmd_infra() {
    local services
    read -r -a services <<<"$INFRA"
    compose up -d --wait "${services[@]}"
    compose run --rm --no-deps storage-setup
}

showcase_main "$@"

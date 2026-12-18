#!/usr/bin/env bash
# Pennywell, the digital-wallet showcase. One command:
#   ./run.sh up [--replace] [--no-build]   build images, start everything, wait until ready, print URLs
#   ./run.sh down | status | logs [service] | reset (also deletes the data)
#   ./run.sh infra                         Postgres, Kafka and Jaeger only, for bootRun
# The shared logic is in ../templates/run.sh, which reads the variables below.
# shellcheck disable=SC2034
# shellcheck source-path=SCRIPTDIR

APP_ID=digital-wallet
APP_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
IMAGES="gateway wallet-service funding-service notification-service outside-world"
HEALTH_URL=http://localhost:31100/api/system/health
INFRA="postgres kafka jaeger"
SECRET_VARS="POSTGRES_PASSWORD WALLET_OWNER_DB_PASSWORD WALLET_DB_PASSWORD FUNDING_DB_PASSWORD NOTIFICATION_DB_PASSWORD
 OUTSIDE_DB_PASSWORD NETWORK_WEBHOOK_SECRET
 GATEWAY_TO_WALLET_TOKEN GATEWAY_TO_FUNDING_TOKEN GATEWAY_TO_NOTIFICATION_TOKEN GATEWAY_TO_OUTSIDE_TOKEN
 FUNDING_TO_WALLET_TOKEN FUNDING_TO_NETWORK_TOKEN"
URLS="Pennywell|http://localhost:31100
API docs|http://localhost:31100/swagger-ui.html
Jaeger|http://localhost:31130
Postgres|localhost:31120 (users and passwords in .env)
Kafka|localhost:31122"

# shellcheck source=../templates/run.sh
source "$APP_DIR/../templates/run.sh"
showcase_main "$@"

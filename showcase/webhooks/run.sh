#!/usr/bin/env bash
# Hookline, the webhooks showcase. One command:
#   ./run.sh up [--replace] [--no-build]   build images, start everything, wait until ready, print the URLs
#   ./run.sh down | status | logs [service] | reset (also deletes the data) | infra (Postgres, Kafka, Jaeger only)
# The shared logic is in ../templates/run.sh, which reads the variables below.
# shellcheck disable=SC2034
# shellcheck source-path=SCRIPTDIR

APP_ID=webhooks
APP_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
IMAGES="gateway orders-service subscription-service delivery-service merchant-app"
HEALTH_URL=http://localhost:31100/api/system/health
INFRA="postgres kafka jaeger"
SECRET_VARS="POSTGRES_PASSWORD ORDERS_DB_PASSWORD SUBSCRIPTIONS_DB_PASSWORD DELIVERY_DB_PASSWORD MERCHANT_DB_PASSWORD"
URLS="UI|http://localhost:31100
API docs|http://localhost:31100/swagger-ui.html
Jaeger|http://localhost:31130
Postgres|localhost:31120 (users and passwords in .env)
Kafka|localhost:31122"

# shellcheck source=../templates/run.sh
source "$APP_DIR/../templates/run.sh"
showcase_main "$@"

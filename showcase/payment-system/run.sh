#!/usr/bin/env bash
# Copperbell, the payment-system showcase. One command:
#   ./run.sh up [--replace] [--no-build]   build images, start everything, wait until ready, print URLs and sign-ins
#   ./run.sh down | status | logs [service] | reset (also deletes the data)
#   ./run.sh infra                         Postgres, Redis, Kafka, Kafka Connect (its REST API on 31142) and Jaeger
# The shared logic is in ../templates/run.sh, which reads the variables below.
# shellcheck disable=SC2034
# shellcheck source-path=SCRIPTDIR

APP_ID=payment-system
APP_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
IMAGES="gateway payment-service card-vault reconciliation-service webhook-service card-network demo-shop"
HEALTH_URL=http://localhost:31100/api/system/health
HEALTH_TIMEOUT="${HEALTH_TIMEOUT:-360}"     # the first start: Kafka, then Connect, then the change stream's snapshot
INFRA="postgres redis kafka connect jaeger"
SECRET_VARS="POSTGRES_PASSWORD PAYMENTS_DB_PASSWORD VAULT_DB_PASSWORD RECONCILIATION_DB_PASSWORD WEBHOOKS_DB_PASSWORD
 CARDNETWORK_DB_PASSWORD SHOP_DB_PASSWORD PAYMENTS_CDC_PASSWORD REDIS_PASSWORD
 VAULT_DATA_KEY PAYMENTS_SECRETS_KEY WEBHOOKS_SECRETS_KEY SHOP_SECRET_KEY
 GATEWAY_TO_PAYMENTS_TOKEN GATEWAY_TO_VAULT_TOKEN GATEWAY_TO_RECONCILIATION_TOKEN GATEWAY_TO_WEBHOOKS_TOKEN
 GATEWAY_TO_NETWORK_TOKEN GATEWAY_TO_SHOP_TOKEN PAYMENTS_TO_VAULT_TOKEN VAULT_TO_NETWORK_TOKEN
 RECONCILIATION_TO_PAYMENTS_TOKEN RECONCILIATION_TO_NETWORK_TOKEN
 DASHBOARD_DEMO_PASSWORD DASHBOARD_OTHER_PASSWORD DASHBOARD_OPERATOR_PASSWORD"
URLS="Dashboard|http://localhost:31100
Demo shop|http://127.0.0.1:31140 (a stand-in; 127.0.0.1 on purpose)
API docs|http://localhost:31100/swagger-ui.html
Jaeger|http://localhost:31130
Postgres|localhost:31120 (users and passwords in .env)
Kafka|localhost:31122"

# shellcheck source=../templates/run.sh
source "$APP_DIR/../templates/run.sh"

# `infra` also publishes Kafka Connect's REST API, for a payment-service started with bootRun.
cmd_infra() {
    local services
    read -r -a services <<<"$INFRA"
    compose -f "$APP_DIR/compose.infra.yaml" up -d --wait "${services[@]}"
}

# The dashboard's accounts, printed by `up` (generated passwords, local only).
print_sign_ins() {
    local user password
    say "Sign in as"
    for user in demo other operator; do
        password="$(sed -n "s/^DASHBOARD_$(echo "$user" | tr '[:lower:]' '[:upper:]')_PASSWORD=//p" "$APP_DIR/.env")"
        printf '  %-16s %s\n' "$user" "$password"
    done
}

showcase_main "$@"
if [ "${1:-}" = up ]; then print_sign_ins; fi

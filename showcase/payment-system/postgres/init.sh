#!/bin/sh
# One database and one user per service. A user owns its own database and may connect to no other: "no service reads
# another's database" is enforced by Postgres. Passwords come from the environment (run.sh generates them into .env on
# the first `up`; nothing secret is committed). Runs once, when the data volume is new (docker-entrypoint-initdb.d);
# the tests that need the real roles run it too.
#
# cardnetwork and shop belong to the two stand-ins for the outside world. They share this server only to keep the
# laptop's memory budget small, and are as closed to Copperbell's services as theirs are to them.
set -eu

secret() {
    value="$(printenv "$1" || true)"
    if [ -z "$value" ]; then
        echo "init.sh: $1 is not set" >&2
        exit 1
    fi
    printf '%s' "$value"
}

for service in payments vault reconciliation webhooks cardnetwork shop; do
    password="$(secret "$(echo "$service" | tr '[:lower:]' '[:upper:]')_DB_PASSWORD")"
    psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
         -v name="$service" -v password="$password" <<'SQL'
CREATE ROLE :"name" LOGIN PASSWORD :'password';
CREATE DATABASE :"name" OWNER :"name";
REVOKE CONNECT ON DATABASE :"name" FROM PUBLIC;
SQL
done

# Debezium's user. It may stream the write-ahead log (REPLICATION) and connect to the payments database; what it may
# read and write there is granted by payment-service's migration (two tables to read, one heartbeat row to update).
password="$(secret PAYMENTS_CDC_PASSWORD)"
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres -v password="$password" <<'SQL'
CREATE ROLE payments_cdc LOGIN REPLICATION PASSWORD :'password';
GRANT CONNECT ON DATABASE payments TO payments_cdc;
-- The default database and the template stay open to the superuser only.
REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
REVOKE CONNECT ON DATABASE template1 FROM PUBLIC;
SQL

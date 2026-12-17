#!/bin/sh
# One database and one user per service. A user owns its own database and may connect to no other: "no service
# reads another's database" is enforced by Postgres. Passwords come from the environment (run.sh generates them
# into .env on the first `up`; nothing secret is committed). Runs once, when the data volume is new
# (docker-entrypoint-initdb.d); the end-to-end test runs it too.
#
# merchant is the demo merchant's database: outside the platform, it shares this server only to keep the laptop's
# memory budget small, and is as closed to the platform's services as theirs are to it.
set -eu

for service in orders subscriptions delivery merchant; do
    variable="$(echo "$service" | tr '[:lower:]' '[:upper:]')_DB_PASSWORD"
    password="$(printenv "$variable" || true)"
    if [ -z "$password" ]; then
        echo "init.sh: $variable is not set" >&2
        exit 1
    fi
    psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
         -v name="$service" -v password="$password" <<'SQL'
CREATE ROLE :"name" LOGIN PASSWORD :'password';
CREATE DATABASE :"name" OWNER :"name";
REVOKE CONNECT ON DATABASE :"name" FROM PUBLIC;
SQL
done

# The default database stays open to the superuser only.
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres -c "REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;"

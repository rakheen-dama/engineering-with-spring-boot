#!/bin/sh
# One database and one user per service. A user may connect to its own database and to no other: "no service reads
# another's database" is enforced by Postgres. Passwords come from the environment (run.sh generates them into .env on
# the first `up`; nothing secret is committed). Runs once, when the data volume is new (docker-entrypoint-initdb.d); the
# tests run it too, so they work with the real users and their real rights.
#
# The wallet has two users. wallet_owner owns the database and its tables and runs the migrations; wallet, which the
# service works as, gets only what the migrations grant it. An owner could always give itself back the right to change
# an entry; wallet can't.
#
# outside belongs to the stand-in for the outside world. It shares this server only to keep the laptop's memory budget
# small, and is as closed to Pennywell's services as theirs are to it.
set -eu

secret() {
    value="$(printenv "$1" || true)"
    if [ -z "$value" ]; then
        echo "init.sh: $1 is not set" >&2
        exit 1
    fi
    printf '%s' "$value"
}

sql() {
    psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres "$@"
}

role() {
    password="$(secret "$(echo "$1" | tr '[:lower:]' '[:upper:]')_DB_PASSWORD")"
    sql -v name="$1" -v password="$password" <<'SQL'
CREATE ROLE :"name" LOGIN PASSWORD :'password';
SQL
}

database() {   # name owner
    sql -v name="$1" -v owner="$2" <<'SQL'
CREATE DATABASE :"name" OWNER :"owner";
REVOKE CONNECT, TEMPORARY ON DATABASE :"name" FROM PUBLIC;
SQL
}

for user in wallet_owner wallet funding notification outside; do
    role "$user"
done
database wallet wallet_owner
for service in funding notification outside; do
    database "$service" "$service"
done
sql <<'SQL'
GRANT CONNECT ON DATABASE wallet TO wallet;
-- The default database and the template stay open to the superuser only.
REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
REVOKE CONNECT ON DATABASE template1 FROM PUBLIC;
SQL

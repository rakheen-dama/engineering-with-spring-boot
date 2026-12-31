#!/bin/sh
# Five databases, two users. counter owns loan-counter's four shards, desks the stand-in's books. A user may connect to its own
# databases and to no other: "no service reads another's database" is enforced by Postgres. Passwords come from the
# environment (run.sh generates them into .env on the first `up`; nothing secret is committed). Runs once, when the data volume
# is new, after the image's own setup of TimescaleDB (docker-entrypoint-initdb.d/zz-init.sh); the tests run it too, so they work
# with the real users and their real rights.
set -eu

: "${COUNTER_DB_PASSWORD:?init.sh: COUNTER_DB_PASSWORD is not set}"
: "${DESKS_DB_PASSWORD:?init.sh: DESKS_DB_PASSWORD is not set}"

sql() {
    psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres "$@"
}

role() {   # name password
    sql -v name="$1" -v password="$2" <<'SQL'
CREATE ROLE :"name" LOGIN PASSWORD :'password';
SQL
}

database() {   # name owner template
    sql -v name="$1" -v owner="$2" -v template="$3" <<'SQL'
CREATE DATABASE :"name" OWNER :"owner" TEMPLATE :"template";
REVOKE CONNECT, TEMPORARY ON DATABASE :"name" FROM PUBLIC;
SQL
}

# TimescaleDB in template1, so the shards are created with it: loan-counter's migrations make hypertables as `counter`, who
# isn't a superuser. The image does this too; here it is on purpose.
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname template1 -c 'CREATE EXTENSION IF NOT EXISTS timescaledb'

role counter "$COUNTER_DB_PASSWORD"
role desks "$DESKS_DB_PASSWORD"
for shard in 0 1 2 3; do
    database "loans_$shard" counter template1
done
database desks desks template0      # plain Postgres: no TimescaleDB, and none of its background workers

sql <<'SQL'
-- The default database and the template stay open to the superuser only.
REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
REVOKE CONNECT ON DATABASE template1 FROM PUBLIC;
SQL

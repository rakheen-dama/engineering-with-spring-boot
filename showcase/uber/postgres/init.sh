#!/bin/sh
# Three databases, two users. ride owns ride-service's database, temporal the two of the Temporal server, which keeps every
# search in them. A user may connect to its own databases and to no other: "no service reads another's database" is enforced
# by Postgres. Passwords come from the environment (run.sh generates them into .env on the first `up`; nothing secret is
# committed). Runs once, when the data volume is new (docker-entrypoint-initdb.d); the tests run it too, so they work with
# the real users and their real rights. Temporal's tables are made by temporal/setup-schema.sh.
set -eu

: "${RIDE_DB_PASSWORD:?init.sh: RIDE_DB_PASSWORD is not set}"
: "${TEMPORAL_DB_PASSWORD:?init.sh: TEMPORAL_DB_PASSWORD is not set}"

sql() {
    psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres "$@"
}

role() {   # name password
    sql -v name="$1" -v password="$2" <<'SQL'
CREATE ROLE :"name" LOGIN PASSWORD :'password';
SQL
}

database() {   # name owner
    sql -v name="$1" -v owner="$2" <<'SQL'
CREATE DATABASE :"name" OWNER :"owner";
REVOKE CONNECT, TEMPORARY ON DATABASE :"name" FROM PUBLIC;
SQL
}

role ride "$RIDE_DB_PASSWORD"
role temporal "$TEMPORAL_DB_PASSWORD"
database rides ride
database temporal temporal
database temporal_visibility temporal
sql <<'SQL'
-- The default database and the template stay open to the superuser only.
REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
REVOKE CONNECT ON DATABASE template1 FROM PUBLIC;
SQL

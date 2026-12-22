#!/bin/sh
# Five databases, two users. activity owns the four shards of activity-service, leaderboard owns leaderboard-service's copy
# of what it needs. A user may connect to its own databases and to no other: "no service reads another's database" is
# enforced by Postgres. Passwords come from the environment (run.sh generates them into .env on the first `up`; nothing
# secret is committed). Runs once, when the data volume is new (docker-entrypoint-initdb.d); the tests run it too, so they
# work with the real users and their real rights.
set -eu

: "${ACTIVITY_DB_PASSWORD:?init.sh: ACTIVITY_DB_PASSWORD is not set}"
: "${LEADERBOARD_DB_PASSWORD:?init.sh: LEADERBOARD_DB_PASSWORD is not set}"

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

role activity "$ACTIVITY_DB_PASSWORD"
role leaderboard "$LEADERBOARD_DB_PASSWORD"
for shard in 0 1 2 3; do
    database "activity_$shard" activity
done
database leaderboard leaderboard
sql <<'SQL'
-- The default database and the template stay open to the superuser only.
REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
REVOKE CONNECT ON DATABASE template1 FROM PUBLIC;
SQL

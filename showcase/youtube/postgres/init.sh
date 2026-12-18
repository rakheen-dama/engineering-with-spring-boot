#!/bin/sh
# One database, `videos`, and one user, `videos`, for video-service: the only service here with a database. The user may
# connect to no other. The password comes from the environment (run.sh generates it into .env on the first `up`; nothing
# secret is committed). Runs once, when the data volume is new (docker-entrypoint-initdb.d); the tests run it too, so
# they work with the real user and its real rights.
set -eu

: "${VIDEO_DB_PASSWORD:?init.sh: VIDEO_DB_PASSWORD is not set}"

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres -v password="$VIDEO_DB_PASSWORD" <<'SQL'
CREATE ROLE videos LOGIN PASSWORD :'password';
CREATE DATABASE videos OWNER videos;
REVOKE CONNECT, TEMPORARY ON DATABASE videos FROM PUBLIC;
-- The default database and the template stay open to the superuser only.
REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
REVOKE CONNECT ON DATABASE template1 FROM PUBLIC;
SQL

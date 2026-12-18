#!/bin/sh
# The app's database and its own user, who owns it and is no superuser. The password comes from the environment (run.sh
# generates it into .env on the first `up`). Runs once, when the data volume is new (docker-entrypoint-initdb.d).
set -eu

: "${THISTLEWICK_DB_PASSWORD:?init.sh: THISTLEWICK_DB_PASSWORD is not set}"

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres -v password="$THISTLEWICK_DB_PASSWORD" <<'SQL'
CREATE ROLE thistlewick LOGIN PASSWORD :'password';
CREATE DATABASE thistlewick OWNER thistlewick;
REVOKE CONNECT ON DATABASE thistlewick FROM PUBLIC;
REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
SQL
# Counts every statement: how QA (and whoever runs this) knows how many page rebuilds there were. The app never asks it.
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname thistlewick -c 'CREATE EXTENSION pg_stat_statements'

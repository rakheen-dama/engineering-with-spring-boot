#!/bin/sh
# Runs once, when the primary's data directory is first created (docker-entrypoint-initdb.d).
set -e

# A role that may stream WAL, and a pg_hba.conf line that lets it connect from another container.
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<SQL
CREATE ROLE replicator WITH REPLICATION LOGIN PASSWORD '$REPLICATOR_PASSWORD';
-- Episode 9b: a commit that asks for synchronous_commit = on waits until replica1 has flushed it.
-- ALTER SYSTEM, not "-c" on the command line: the entrypoint's temporary init server gets the
-- command-line settings too, and with no standby connected its own commits would wait forever.
ALTER SYSTEM SET synchronous_standby_names = 'replica1';
SQL

echo "host replication replicator all scram-sha-256" >> "$PGDATA/pg_hba.conf"

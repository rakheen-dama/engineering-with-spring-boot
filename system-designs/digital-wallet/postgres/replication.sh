#!/bin/sh
# Runs once, when the primary's data directory is first created (docker-entrypoint-initdb.d), after init.sql made the
# `replicator` role: lets it stream WAL from another container (episode 11's replica). "all" in pg_hba.conf's
# database column doesn't cover replication connections, so they get their own line.
set -e
echo "host replication replicator all scram-sha-256" >> "$PGDATA/pg_hba.conf"

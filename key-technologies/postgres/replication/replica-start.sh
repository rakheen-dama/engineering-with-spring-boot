#!/bin/sh
# Starts a hot standby of $PRIMARY_HOST: copy its data directory once, then follow its WAL.
set -e

if [ ! -s "$PGDATA/PG_VERSION" ]; then
  mkdir -p "$PGDATA"
  until pg_basebackup --pgdata="$PGDATA" --host="$PRIMARY_HOST" --username=replicator \
      --wal-method=stream --write-recovery-conf; do
    echo "waiting for $PRIMARY_HOST"
    sleep 1
  done
  # Name the standby, so the primary's synchronous_standby_names can refer to it.
  echo "primary_conninfo = 'host=$PRIMARY_HOST port=5432 user=replicator password=$PGPASSWORD application_name=replica1'" \
    >> "$PGDATA/postgresql.auto.conf"
  # The copy carries the primary's ALTER SYSTEM; on the standby it means nothing.
  sed -i '/synchronous_standby_names/d' "$PGDATA/postgresql.auto.conf"
  chmod 0700 "$PGDATA"
fi

exec postgres

#!/bin/sh
# Episode 11: a hot standby of $PRIMARY_HOST. Copies its data directory once (pg_basebackup), then follows its WAL.
# Balance reads go here when wallet.balance-reads is replica or replica-lsn. Its arguments go to postgres: a standby
# refuses to recover with max_connections or max_prepared_transactions lower than the primary's.
set -e

if [ ! -s "$PGDATA/PG_VERSION" ]; then
  mkdir -p "$PGDATA"
  # --checkpoint=fast: the default (spread) waits for a checkpoint paced over checkpoint_timeout, minutes on a busy
  # primary.
  until pg_basebackup --pgdata="$PGDATA" --host="$PRIMARY_HOST" --username=replicator \
      --wal-method=stream --write-recovery-conf --checkpoint=fast; do
    echo "waiting for $PRIMARY_HOST"
    sleep 1
  done
  chmod 0700 "$PGDATA"
fi

exec postgres "$@"

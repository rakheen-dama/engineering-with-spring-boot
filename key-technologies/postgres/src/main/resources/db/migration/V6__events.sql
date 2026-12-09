-- Episode 8: six months of events, kept twice. Retention removes the oldest month.

-- One big table. Autovacuum is off for it (and for the partitions), so no vacuum writes WAL while a contract
-- measures it; in production autovacuum would later read the table again to clean up after the DELETE.
CREATE TABLE events_single (
    id         bigint      NOT NULL,
    created_at timestamptz NOT NULL,
    payload    text        NOT NULL
) WITH (autovacuum_enabled = false);
CREATE INDEX events_single_created ON events_single (created_at);

-- The same rows, one partition per month. The index is created on every partition. (EventsData creates
-- the partitions, so it can recreate one that retention dropped.)
CREATE TABLE events_partitioned (
    id         bigint      NOT NULL,
    created_at timestamptz NOT NULL,
    payload    text        NOT NULL
) PARTITION BY RANGE (created_at);
CREATE INDEX events_partitioned_created ON events_partitioned (created_at);

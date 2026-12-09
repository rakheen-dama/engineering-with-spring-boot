-- Episode 7: keep seven days. Three tables with the same columns; what differs is how old rows leave.

-- ❌ One-day chunks, emptied row by row with DELETE.
CREATE TABLE cpu_delete (
    time  timestamptz      NOT NULL,
    host  text             NOT NULL,
    usage double precision NOT NULL
) WITH (tsdb.hypertable, tsdb.partition_column = 'time', tsdb.chunk_interval = '1 day',
        tsdb.enable_columnstore = false);

-- ❌ Chunks of 30 days. drop_chunks only drops a chunk whose whole range is older than the cut-off, so a chunk
-- that also holds this week's rows stays, with every old row in it.
CREATE TABLE cpu_month_chunks (
    time  timestamptz      NOT NULL,
    host  text             NOT NULL,
    usage double precision NOT NULL
) WITH (tsdb.hypertable, tsdb.partition_column = 'time', tsdb.chunk_interval = '30 days',
        tsdb.enable_columnstore = false);

-- One-day chunks, dropped whole: a retention policy (add_retention_policy) calls drop_chunks on a schedule.
CREATE TABLE cpu_drop (
    time  timestamptz      NOT NULL,
    host  text             NOT NULL,
    usage double precision NOT NULL
) WITH (tsdb.hypertable, tsdb.partition_column = 'time', tsdb.chunk_interval = '1 day',
        tsdb.enable_columnstore = false);

-- Episode 8: raw samples kept seven days, hourly rollups kept for good.
CREATE TABLE cpu_tier (
    time  timestamptz      NOT NULL,
    host  text             NOT NULL,
    usage double precision NOT NULL
) WITH (tsdb.hypertable, tsdb.partition_column = 'time', tsdb.chunk_interval = '1 day',
        tsdb.enable_columnstore = false);

CREATE MATERIALIZED VIEW cpu_tier_1h WITH (timescaledb.continuous, timescaledb.materialized_only = true) AS
SELECT time_bucket('1 hour', time) AS bucket, host, sum(usage) AS sum, count(*) AS samples
FROM cpu_tier
GROUP BY bucket, host
WITH NO DATA;

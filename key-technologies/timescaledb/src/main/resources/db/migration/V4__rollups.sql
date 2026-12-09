-- Episodes 5 and 6: downsampling with continuous aggregates. A continuous aggregate is a materialized view that
-- TimescaleDB keeps in a hypertable of its own and refreshes incrementally: a refresh recomputes only the buckets
-- whose raw rows changed since the last one. Created WITH NO DATA: the strategies refresh them explicitly.

-- Episode 5. The agents back off under load (fleet_reports), so a busy minute holds fewer samples.
CREATE TABLE cpu_dash (
    time  timestamptz      NOT NULL,
    host  text             NOT NULL,
    usage double precision NOT NULL
) WITH (tsdb.hypertable, tsdb.partition_column = 'time', tsdb.chunk_interval = '1 day',
        tsdb.enable_columnstore = false);

-- One row per host per minute. A rollup keeps what can be combined again: min, max, sum and count.
-- avg is here only for the misuse below.
CREATE MATERIALIZED VIEW cpu_dash_1m WITH (timescaledb.continuous, timescaledb.materialized_only = true) AS
SELECT time_bucket('1 minute', time) AS bucket, host,
       min(usage) AS min, max(usage) AS max, sum(usage) AS sum, count(*) AS samples, avg(usage) AS avg
FROM cpu_dash
GROUP BY bucket, host
WITH NO DATA;

-- ❌ The hour from the minutes' averages: every minute weighs the same, however many samples it held.
CREATE MATERIALIZED VIEW cpu_dash_1h_avg WITH (timescaledb.continuous, timescaledb.materialized_only = true) AS
SELECT time_bucket('1 hour', bucket) AS bucket, host, avg(avg) AS avg
FROM cpu_dash_1m
GROUP BY 1, host
WITH NO DATA;

-- The hour from the minutes' sums and counts: exactly what the raw samples give.
CREATE MATERIALIZED VIEW cpu_dash_1h WITH (timescaledb.continuous, timescaledb.materialized_only = true) AS
SELECT time_bucket('1 hour', bucket) AS bucket, host,
       min(min) AS min, max(max) AS max, sum(sum) AS sum, sum(samples) AS samples
FROM cpu_dash_1m
GROUP BY 1, host
WITH NO DATA;

-- Episode 6: the same per-minute rollup twice, differing only in what a query sees past the last refresh.
CREATE TABLE cpu_live (
    time  timestamptz      NOT NULL,
    host  text             NOT NULL,
    usage double precision NOT NULL
) WITH (tsdb.hypertable, tsdb.partition_column = 'time', tsdb.chunk_interval = '1 day',
        tsdb.enable_columnstore = false);

-- ❌ Materialized only: the minutes since the last refresh do not exist yet.
CREATE MATERIALIZED VIEW cpu_live_1m_materialized WITH (timescaledb.continuous, timescaledb.materialized_only = true) AS
SELECT time_bucket('1 minute', time) AS bucket, host, sum(usage) AS sum, count(*) AS samples
FROM cpu_live
GROUP BY bucket, host
WITH NO DATA;

-- Real-time: the materialized buckets up to the watermark, UNION ALL the raw rows after it, aggregated on read.
CREATE MATERIALIZED VIEW cpu_live_1m_realtime WITH (timescaledb.continuous, timescaledb.materialized_only = false) AS
SELECT time_bucket('1 minute', time) AS bucket, host, sum(usage) AS sum, count(*) AS samples
FROM cpu_live
GROUP BY bucket, host
WITH NO DATA;

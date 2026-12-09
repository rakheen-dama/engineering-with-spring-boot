-- Episode 9, the capstone: a monitoring system. Agents send CPU samples every 10 s; the dashboard charts any
-- range from the last hour (per minute) to the last month (per hour). The requirement as first stated: keep
-- 10-second samples for a year. Both tables convert chunks older than a day to the columnstore.

-- ❌ One tier: the raw samples are kept a year, and every chart is computed from them.
CREATE TABLE mon_single (
    time  timestamptz      NOT NULL,
    host  text             NOT NULL,
    usage double precision NOT NULL
) WITH (tsdb.hypertable, tsdb.partition_column = 'time', tsdb.chunk_interval = '1 day',
        tsdb.segmentby = 'host', tsdb.orderby = 'time DESC');
CALL remove_columnstore_policy('mon_single');

-- Tiers: raw samples for 2 days, per-minute rollups for 14 days, hourly rollups for good.
CREATE TABLE mon_raw (
    time  timestamptz      NOT NULL,
    host  text             NOT NULL,
    usage double precision NOT NULL
) WITH (tsdb.hypertable, tsdb.partition_column = 'time', tsdb.chunk_interval = '1 day',
        tsdb.segmentby = 'host', tsdb.orderby = 'time DESC');
CALL remove_columnstore_policy('mon_raw');

-- Real-time (materialized_only = false): a chart of the last minutes reads the raw tail past the watermark.
CREATE MATERIALIZED VIEW mon_1m WITH (timescaledb.continuous, timescaledb.materialized_only = false) AS
SELECT time_bucket('1 minute', time) AS bucket, host,
       min(usage) AS min, max(usage) AS max, sum(usage) AS sum, count(*) AS samples
FROM mon_raw
GROUP BY bucket, host
WITH NO DATA;

-- Rolled up from the minutes (a hierarchical continuous aggregate), combining sums and counts, not averages.
CREATE MATERIALIZED VIEW mon_1h WITH (timescaledb.continuous, timescaledb.materialized_only = false) AS
SELECT time_bucket('1 hour', bucket) AS bucket, host,
       min(min) AS min, max(max) AS max, sum(sum) AS sum, sum(samples) AS samples
FROM mon_1m
GROUP BY 1, host
WITH NO DATA;

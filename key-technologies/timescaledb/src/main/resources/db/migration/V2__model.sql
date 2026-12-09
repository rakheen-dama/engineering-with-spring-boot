-- Episode 1: the cpu measurement. host is the tag (what queries filter and group by), usage the field
-- (the measured value), time the timestamp. A series is one host's run of samples.

-- Plain Postgres: one heap, one index. Every insert lands in the same index, whose working set grows forever.
CREATE TABLE cpu_plain (
    time  timestamptz      NOT NULL,
    host  text             NOT NULL,
    usage double precision NOT NULL
);
CREATE INDEX cpu_plain_host_time ON cpu_plain (host, time DESC);

-- A hypertable: the same columns, partitioned by time into one chunk per day. Inserts go to the newest chunk;
-- a query on a time range reads only the chunks that overlap it. TimescaleDB also adds an index on (time DESC).
CREATE TABLE cpu (
    time  timestamptz      NOT NULL,
    host  text             NOT NULL,
    usage double precision NOT NULL
) WITH (tsdb.hypertable, tsdb.partition_column = 'time', tsdb.chunk_interval = '1 day',
        tsdb.enable_columnstore = false);   -- episode 2 is the columnstore; this one stays rows
CREATE INDEX cpu_host_time ON cpu (host, time DESC);

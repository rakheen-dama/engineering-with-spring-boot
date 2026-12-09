-- Episodes 2-4: the columnstore. TimescaleDB 2.32 adds a columnstore policy ("compress after 1 day") to every
-- hypertable that has the columnstore on. A policy measures age against the wall clock, and the test data is
-- fixed days in January 2026, so the job scheduler would convert chunks in the middle of a test. These tables
-- drop that policy: the strategies convert chunks themselves, which is what the policy's job calls.

-- Episode 2. Rows as written: a heap tuple per sample (a 24-byte header, then the columns), plus two indexes.
CREATE TABLE cpu_rowstore (
    time  timestamptz      NOT NULL,
    host  text             NOT NULL,
    usage double precision NOT NULL
) WITH (tsdb.hypertable, tsdb.partition_column = 'time', tsdb.chunk_interval = '1 day',
        tsdb.enable_columnstore = false);
CREATE INDEX cpu_rowstore_host_time ON cpu_rowstore (host, time DESC);

-- Episode 2. The same, but an old chunk can become columns: one row per batch of up to 1,000 samples of one
-- host (segmentby), sorted by time (orderby), each column compressed on its own.
CREATE TABLE cpu_columnstore (
    time  timestamptz      NOT NULL,
    host  text             NOT NULL,
    usage double precision NOT NULL
) WITH (tsdb.hypertable, tsdb.partition_column = 'time', tsdb.chunk_interval = '1 day',
        tsdb.segmentby = 'host', tsdb.orderby = 'time DESC');
CREATE INDEX cpu_columnstore_host_time ON cpu_columnstore (host, time DESC);
CALL remove_columnstore_policy('cpu_columnstore');

-- Episodes 3 and 4: the requests measurement. request_id is unique per request: millions of values.

-- Episode 3, the misuse: segment by the request id, as if it were a tag. Every segment holds one row.
CREATE TABLE requests_by_request (
    time       timestamptz      NOT NULL,
    host       text             NOT NULL,
    request_id text             NOT NULL,
    latency_ms double precision NOT NULL
) WITH (tsdb.hypertable, tsdb.partition_column = 'time', tsdb.chunk_interval = '1 day',
        tsdb.segmentby = 'request_id', tsdb.orderby = 'time DESC');
CALL remove_columnstore_policy('requests_by_request');

-- Episodes 3 and 4: segment by the host (the tag); the request id is just a value in the batch.
CREATE TABLE requests_by_host (
    time       timestamptz      NOT NULL,
    host       text             NOT NULL,
    request_id text             NOT NULL,
    latency_ms double precision NOT NULL
) WITH (tsdb.hypertable, tsdb.partition_column = 'time', tsdb.chunk_interval = '1 day',
        tsdb.segmentby = 'host', tsdb.orderby = 'time DESC');
CALL remove_columnstore_policy('requests_by_host');

-- Episode 4: the same, plus a bloom filter of each batch's request ids, stored next to the batch.
CREATE TABLE requests_bloom (
    time       timestamptz      NOT NULL,
    host       text             NOT NULL,
    request_id text             NOT NULL,
    latency_ms double precision NOT NULL
) WITH (tsdb.hypertable, tsdb.partition_column = 'time', tsdb.chunk_interval = '1 day',
        tsdb.segmentby = 'host', tsdb.orderby = 'time DESC', tsdb.sparse_index = 'bloom(request_id)');
CALL remove_columnstore_policy('requests_bloom');

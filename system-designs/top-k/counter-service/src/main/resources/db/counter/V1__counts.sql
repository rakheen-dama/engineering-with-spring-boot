-- One shard's counts. Every shard has the same tables; which ones are written and read depends on the options
-- (CounterProperties). Counts are added with INSERT ... ON CONFLICT DO UPDATE, one row per (video, bucket) per flush.

-- Views per (video, hour), as in the source. A hypertable (one chunk per week) so that episode 8b's continuous
-- aggregates can be built on it. No columnstore: rows here are updated, not appended once.
CREATE TABLE views_by_hour (
    hour     timestamptz NOT NULL,
    video_id text        NOT NULL,
    views    bigint      NOT NULL,
    PRIMARY KEY (video_id, hour)
) WITH (tsdb.hypertable, tsdb.partition_column = 'hour', tsdb.chunk_interval = '7 days',
        tsdb.enable_columnstore = false);
-- An hour's top K as an index read (episode 8's rollups and 8b): the K first entries for that hour.
CREATE INDEX views_by_hour_top ON views_by_hour (hour, views DESC, video_id);

-- Episode 8's rollups: the same counts per day, per month and in total, each indexed for its top K.
CREATE TABLE views_by_day (
    day      timestamptz NOT NULL,
    video_id text        NOT NULL,
    views    bigint      NOT NULL,
    PRIMARY KEY (video_id, day)
);
CREATE INDEX views_by_day_top ON views_by_day (day, views DESC, video_id);

CREATE TABLE views_by_month (
    month    timestamptz NOT NULL,
    video_id text        NOT NULL,
    views    bigint      NOT NULL,
    PRIMARY KEY (video_id, month)
);
CREATE INDEX views_by_month_top ON views_by_month (month, views DESC, video_id);

CREATE TABLE views_total (
    video_id text   PRIMARY KEY,
    views    bigint NOT NULL
);
CREATE INDEX views_total_top ON views_total (views DESC, video_id);

-- Episode 9: views per (video, minute), kept for three hours (the running sum drops older hour chunks).
CREATE TABLE views_by_minute (
    minute   timestamptz NOT NULL,
    video_id text        NOT NULL,
    views    bigint      NOT NULL,
    PRIMARY KEY (video_id, minute)
) WITH (tsdb.hypertable, tsdb.partition_column = 'minute', tsdb.chunk_interval = '1 hour',
        tsdb.enable_columnstore = false);

-- Episode 9's running count for [position - 60 min, position), and the position (one row; null before the first).
CREATE TABLE views_last_hour (
    video_id text   PRIMARY KEY,
    views    bigint NOT NULL
);
CREATE INDEX views_last_hour_top ON views_last_hour (views DESC, video_id);

CREATE TABLE slide (
    id       int PRIMARY KEY CHECK (id = 1),
    position timestamptz
);
INSERT INTO slide VALUES (1, NULL);

-- Episode 5: the next offset to read of each partition counted on this shard, written in the same transaction as
-- that partition's counts.
CREATE TABLE offsets (
    topic       text   NOT NULL,
    partition   int    NOT NULL,
    next_offset bigint NOT NULL,
    PRIMARY KEY (topic, partition)
);

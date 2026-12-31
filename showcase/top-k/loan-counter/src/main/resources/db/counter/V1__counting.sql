-- One shard (contracts/counting.md, "The shards"). All of them have the same tables; `published` and `snapshot_revision` are
-- used on shard 0 only. Title ids compare as bytes, whatever the server's own order is: every shard cuts its list at 1,000 in
-- the order in which the lists are merged.

-- Which shard this is. Written at the first start; with anything else later, loan-counter doesn't start.
CREATE TABLE shard_identity (
    id         int  PRIMARY KEY CHECK (id = 1),
    shard      int  NOT NULL,
    shards     int  NOT NULL,
    partitions int  NOT NULL,
    time_zone  text NOT NULL
);

CREATE TABLE imports (
    name        text        PRIMARY KEY,
    imported_at timestamptz NOT NULL
);

-- The minute that the last 60 minutes stand at: the last one of them. Whoever writes to this shard locks this row first.
CREATE TABLE window_position (
    id     int PRIMARY KEY CHECK (id = 1),
    minute timestamptz
);
INSERT INTO window_position VALUES (1, NULL);

-- Which copy of a request counts here.
CREATE TABLE request_keys (
    request_key text        PRIMARY KEY,
    copy        text        NOT NULL,
    received_at timestamptz NOT NULL
);
CREATE INDEX request_keys_received ON request_keys (received_at);

-- Loans per title and stretch of time. The hypertables have no index on the time alone, which is what TimescaleDB would add:
-- for the newest hour, which the statistics don't know yet, the planner would take it and sort the whole hour.
CREATE TABLE loans_by_minute (
    minute   timestamptz      NOT NULL,
    title_id text COLLATE "C" NOT NULL,
    loans    bigint           NOT NULL,
    PRIMARY KEY (title_id, minute)
) WITH (tsdb.hypertable, tsdb.partition_column = 'minute', tsdb.chunk_interval = '1 hour',
        tsdb.create_default_indexes = false, tsdb.enable_columnstore = false);
CREATE INDEX loans_by_minute_top ON loans_by_minute (minute, loans DESC, title_id);

CREATE TABLE loans_by_hour (
    hour     timestamptz      NOT NULL,
    title_id text COLLATE "C" NOT NULL,
    loans    bigint           NOT NULL,
    PRIMARY KEY (title_id, hour)
) WITH (tsdb.hypertable, tsdb.partition_column = 'hour', tsdb.chunk_interval = '7 days',
        tsdb.create_default_indexes = false, tsdb.enable_columnstore = false);
CREATE INDEX loans_by_hour_top ON loans_by_hour (hour, loans DESC, title_id);

-- `day` and `month`: the first moment of it in the network's time zone.
CREATE TABLE loans_by_day (
    day      timestamptz      NOT NULL,
    title_id text COLLATE "C" NOT NULL,
    loans    bigint           NOT NULL,
    PRIMARY KEY (title_id, day)
);
CREATE INDEX loans_by_day_top ON loans_by_day (day, loans DESC, title_id);

CREATE TABLE loans_by_month (
    month    timestamptz      NOT NULL,
    title_id text COLLATE "C" NOT NULL,
    loans    bigint           NOT NULL,
    PRIMARY KEY (title_id, month)
);
CREATE INDEX loans_by_month_top ON loans_by_month (month, loans DESC, title_id);

CREATE TABLE loans_ever (
    title_id text COLLATE "C" PRIMARY KEY,
    loans    bigint           NOT NULL
);
CREATE INDEX loans_ever_top ON loans_ever (loans DESC, title_id);

-- The sum of the minutes that are in the window. A title with none has no row.
CREATE TABLE loans_last_hour (
    title_id text COLLATE "C" PRIMARY KEY,
    loans    bigint           NOT NULL
);
CREATE INDEX loans_last_hour_top ON loans_last_hour (loans DESC, title_id);

-- All titles together. `ever` starts in 1970.
CREATE TABLE window_totals (
    kind          text        NOT NULL CHECK (kind IN ('minute', 'hour', 'day', 'month', 'ever')),
    start         timestamptz NOT NULL,
    loans         bigint      NOT NULL,
    came_in_later bigint      NOT NULL,
    PRIMARY KEY (kind, start)
);

-- How far each partition is counted, written with the counts. `counted_up_to` is the mark; null until there is one.
CREATE TABLE positions (
    partition     int    PRIMARY KEY,
    topic_id      text   NOT NULL,
    next_offset   bigint NOT NULL CHECK (next_offset >= 0),
    counted_up_to timestamptz
);

-- What this shard has ever counted, skipped (requests, not loans) and written.
CREATE TABLE tallies (
    id          int    PRIMARY KEY CHECK (id = 1),
    loans       bigint NOT NULL,
    repeats     bigint NOT NULL,
    row_updates bigint NOT NULL
);
INSERT INTO tallies VALUES (1, 0, 0, 0);

-- Loans that aren't counted, because they couldn't be read or the database refused them. They are in Kafka under these offsets
-- for 14 days. Any window that [loaned_from, loaned_to) touches is incomplete.
CREATE TABLE set_aside (
    id           bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    partition    int         NOT NULL,
    first_offset bigint      NOT NULL,
    last_offset  bigint      NOT NULL,
    request_key  text,
    copy         text,
    loans        bigint      NOT NULL,
    reason       text        NOT NULL CHECK (reason IN ('unreadable', 'refused-by-database')),
    loaned_from  timestamptz NOT NULL,
    loaned_to    timestamptz NOT NULL,
    set_aside_at timestamptz NOT NULL
);

-- Loans that Kafka didn't have any more. `to_offset` is null if nobody can know.
CREATE TABLE gaps (
    id          bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    partition   int         NOT NULL,
    reason      text        NOT NULL CHECK (reason IN ('records-expired', 'log-shorter', 'topic-recreated')),
    from_offset bigint      NOT NULL,
    to_offset   bigint,
    loaned_from timestamptz NOT NULL,
    loaned_to   timestamptz NOT NULL,
    noticed_at  timestamptz NOT NULL
);

-- Shard 0: the sheets that have been sent, and with which figures.
CREATE TABLE published (
    key           text        PRIMARY KEY,
    revision      bigint      NOT NULL,
    loans         bigint      NOT NULL,
    came_in_later bigint      NOT NULL,
    status        text        NOT NULL CHECK (status IN ('open', 'final', 'incomplete')),
    sent_at       timestamptz NOT NULL
);

CREATE SEQUENCE snapshot_revision;

-- One shard of activity-service. Every shard has the same tables; which shard a row is on is decided by Shards.

CREATE TABLE athletes (
    id      text PRIMARY KEY,
    country text NOT NULL
);

-- One row per direction, on the first athlete's shard: "who are my friends" reads one shard. The primary key already
-- finds an athlete's friends (its first column); a second index on athlete_id alone would add nothing.
CREATE TABLE friendships (
    athlete_id text NOT NULL,
    friend_id  text NOT NULL,
    PRIMARY KEY (athlete_id, friend_id)
);

CREATE TABLE activities (
    id          uuid        PRIMARY KEY,               -- UUIDv7, made on the phone: the activity's identity offline
    athlete_id  text        NOT NULL,
    type        text        NOT NULL,
    state       text        NOT NULL CHECK (state IN ('RECORDING', 'COMPLETE', 'DELETED')),
    states      jsonb       NOT NULL,                  -- the log of STARTED / PAUSED / COMPLETE with the phone's times
    started_at  timestamptz NOT NULL,
    ended_at    timestamptz,
    distance_m  int         NOT NULL DEFAULT 0,
    moving_s    int         NOT NULL DEFAULT 0,        -- pauses left out
    elapsed_s   int         NOT NULL DEFAULT 0,        -- pauses included
    points      int         NOT NULL DEFAULT 0,
    archived    boolean     NOT NULL DEFAULT false,    -- the route is in object storage (episode 7b)
    version     bigint      NOT NULL DEFAULT 1         -- goes up with every change; events carry it
);
CREATE INDEX activities_feed ON activities (athlete_id, ended_at DESC, id DESC) WHERE state = 'COMPLETE';

-- Points of an activity that isn't complete yet, as they were sent: one row per request. `first` is the position of
-- the chunk's first point in the recording, so a chunk that is sent twice is stored once (episode 5).
CREATE TABLE upload_chunks (
    activity_id uuid  NOT NULL,
    first       int   NOT NULL,
    points      int   NOT NULL,
    data        bytea NOT NULL,                        -- RouteCodec
    PRIMARY KEY (activity_id, first)
);

-- Episode 6, rows ❌: a row per GPS point.
CREATE TABLE route_points (
    activity_id uuid             NOT NULL,
    seq         int              NOT NULL,
    lat         double precision NOT NULL,
    lon         double precision NOT NULL,
    at          timestamptz      NOT NULL,
    PRIMARY KEY (activity_id, seq)
);

-- Episode 6, packed: a row per route. Partitioned by the month the activity started, so old months leave by dropping
-- a partition (episode 7b). Partitions are created when a month's first route arrives (Partitions).
CREATE TABLE routes (
    month       date  NOT NULL,
    activity_id uuid  NOT NULL,
    data        bytea NOT NULL,                        -- RouteCodec
    PRIMARY KEY (month, activity_id)
) PARTITION BY RANGE (month);

-- What other services must hear (episode 10), written in the same transaction as the change.
CREATE TABLE outbox (
    id          bigserial PRIMARY KEY,
    topic       text NOT NULL,
    key         text NOT NULL,
    payload     text NOT NULL,
    traceparent text
);

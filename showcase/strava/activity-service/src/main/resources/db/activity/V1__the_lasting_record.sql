-- One shard of activity-service: everything of the athletes it holds. Every shard has the same tables (Shards says who is
-- where). Ids are compared byte by byte (COLLATE "C"), as the service compares them when it merges what the shards said.

CREATE TABLE athletes (
    id      text COLLATE "C" PRIMARY KEY,
    name    text NOT NULL,
    country text NOT NULL
);
CREATE INDEX athletes_by_name ON athletes (lower(name) COLLATE "C", id);

-- What an athlete says about another: yes, or no longer. Two are friends while both say yes. A withdrawn yes stays as a row:
-- others have copies, which must hear of it.
CREATE SEQUENCE friendship_versions;
CREATE TABLE friendships (
    athlete_id text COLLATE "C" NOT NULL REFERENCES athletes,
    friend_id  text COLLATE "C" NOT NULL,
    accepted   boolean     NOT NULL,
    version    bigint      NOT NULL,           -- up with every change of the answer, for this pair
    changed_at timestamptz NOT NULL,           -- when it was said: a no hides the requests that are older
    PRIMARY KEY (athlete_id, friend_id)
);
CREATE INDEX friendships_yes_to ON friendships (friend_id) WHERE accepted;

-- Saved activities. The phone makes the id, and friends see it, so it names an activity only together with the athlete. A
-- deleted one stays as a row without its places: a phone that never heard that it was saved may send it again.
CREATE TABLE activities (
    athlete_id  text COLLATE "C" NOT NULL REFERENCES athletes,
    id          uuid        NOT NULL,
    type        text        NOT NULL CHECK (type IN ('RUN', 'RIDE')),
    state       text        NOT NULL CHECK (state IN ('COMPLETE', 'DELETED')),
    states      jsonb       NOT NULL,          -- what was pressed, and when by the phone's clock
    started_at  timestamptz NOT NULL,
    ended_at    timestamptz NOT NULL,
    distance_m  bigint      NOT NULL CHECK (distance_m >= 0),        -- pauses left out
    moving_s    int         NOT NULL CHECK (moving_s >= 0),          -- pauses left out
    elapsed_s   int         NOT NULL CHECK (elapsed_s >= 0),
    points      int         NOT NULL CHECK (points >= 0),
    country     text        NOT NULL,          -- the athlete's when it was saved: it stays on that country's boards
    outline     jsonb       NOT NULL,          -- {"lat": [...], "lon": [...]}, at most 64 points
    archived    boolean     NOT NULL DEFAULT false,     -- the route is read from object storage
    copied      boolean     NOT NULL DEFAULT false,     -- there may be a copy there: set before one is written
    version     bigint      NOT NULL DEFAULT 1,         -- one more with every change; events carry it
    PRIMARY KEY (athlete_id, id)
);
CREATE INDEX activities_feed ON activities (athlete_id, ended_at DESC, id DESC) WHERE state = 'COMPLETE';
CREATE INDEX activities_to_forget ON activities (athlete_id, id) WHERE state = 'DELETED' AND copied;

-- Points of activities that aren't complete yet, as they were sent: a row per request, at the position of its first point.
CREATE TABLE upload_chunks (
    athlete_id  text COLLATE "C" NOT NULL REFERENCES athletes,
    activity_id uuid        NOT NULL,
    first       int         NOT NULL,
    points      int         NOT NULL,
    data        bytea       NOT NULL,          -- RouteCodec
    received_at timestamptz NOT NULL,          -- by the server's clock: uploads nobody went on with are forgotten
    PRIMARY KEY (athlete_id, activity_id, first)
);

-- A row per route, in the partition of the month it was started, so old months leave by dropping a partition. Those are made
-- when a month's first route arrives (RouteTable).
CREATE TABLE routes (
    month       date  NOT NULL,
    athlete_id  text COLLATE "C" NOT NULL,
    activity_id uuid  NOT NULL,
    data        bytea NOT NULL,                -- RouteCodec
    PRIMARY KEY (month, athlete_id, activity_id)
) PARTITION BY RANGE (month);

-- What others must hear, written in the transaction of the change (contracts/events.md).
CREATE TABLE outbox (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    topic       text NOT NULL,
    key         text NOT NULL,
    payload     text NOT NULL,
    traceparent text                           -- the trace of the request that made the change
);

-- The Kafka topics, by their id, that were told everything this shard has.
CREATE TABLE told_topics (
    topic    text PRIMARY KEY,
    topic_id text NOT NULL
);

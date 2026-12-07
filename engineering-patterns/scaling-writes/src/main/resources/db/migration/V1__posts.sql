-- Episode 1 (naive): one fat row per post. Content and counters live together, and the
-- "trending" and "most viewed" indexes cover the counters, so no counter update can be a
-- HOT update: every like writes a new row version AND a new entry in every index.
CREATE TABLE posts (
    id         BIGINT PRIMARY KEY,
    user_id    BIGINT      NOT NULL,
    content    TEXT        NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    like_count BIGINT      NOT NULL DEFAULT 0,
    view_count BIGINT      NOT NULL DEFAULT 0
);
CREATE INDEX posts_user_idx        ON posts (user_id, created_at);
CREATE INDEX posts_trending_idx    ON posts (like_count DESC);
CREATE INDEX posts_most_viewed_idx ON posts (view_count DESC);

CREATE SEQUENCE post_ids;

-- Episode 2 (split): the same post, split by access pattern (vertical partitioning).

-- Written once, read many times. Keeps its B-tree indexes.
CREATE TABLE post_content (
    post_id    BIGINT PRIMARY KEY,
    user_id    BIGINT      NOT NULL,
    content    TEXT        NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX post_content_user_idx ON post_content (user_id, created_at);

-- Written constantly. Narrow, no index on the counter, and half of each page left free,
-- so an update can put the new row version on the same page: a HOT update, no index writes.
CREATE TABLE post_metrics (
    post_id    BIGINT PRIMARY KEY,
    like_count BIGINT NOT NULL DEFAULT 0
) WITH (fillfactor = 50);

-- Views are append-only events, the way a log-structured or time-series store would take them.
-- No foreign key and no B-tree: a BRIN index on time costs almost nothing to maintain.
-- Per-post view totals would come from a periodic rollup (out of scope here).
CREATE TABLE post_view_events (
    post_id   BIGINT      NOT NULL,
    viewed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX post_view_events_time_idx ON post_view_events USING brin (viewed_at);

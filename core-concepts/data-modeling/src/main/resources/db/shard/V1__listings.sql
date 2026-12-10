-- Episode 6: every shard database holds the same table; the shard key decides which rows land where.
CREATE TABLE listings (
    id         bigint      PRIMARY KEY,
    seller_id  bigint      NOT NULL,
    title      text        NOT NULL,
    created_at timestamptz NOT NULL
);
CREATE INDEX ON listings (seller_id, created_at DESC);
CREATE INDEX ON listings (created_at DESC);

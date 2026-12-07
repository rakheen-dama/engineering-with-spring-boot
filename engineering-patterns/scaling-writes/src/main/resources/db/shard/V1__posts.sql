-- One copy of this schema per shard database (ewsb_shard_0, ewsb_shard_1, ...).
-- `slot` is the post owner's hash slot (episode 7 moves posts a slot at a time).
CREATE TABLE posts (
    id         BIGINT PRIMARY KEY,
    slot       INT         NOT NULL,
    user_id    BIGINT      NOT NULL,
    country    TEXT        NOT NULL,
    content    TEXT        NOT NULL,
    like_count BIGINT      NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX posts_user_idx ON posts (user_id);
CREATE INDEX posts_slot_idx ON posts (slot);

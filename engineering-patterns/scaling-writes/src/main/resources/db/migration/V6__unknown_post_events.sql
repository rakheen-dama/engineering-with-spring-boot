-- Queued strategies acknowledge a like before anything looks at the database, so they cannot
-- refuse a like on a post that does not exist the way `split` does. The writers park such
-- events here instead of dropping them: acknowledged events are never lost silently.
CREATE TABLE unknown_post_events (
    post_id     BIGINT      NOT NULL,
    kind        TEXT        NOT NULL,   -- 'like' or 'view'
    events      BIGINT      NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

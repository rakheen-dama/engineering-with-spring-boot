-- Episode 8: a hot post's likes are spread over several slot rows, one per partition they
-- arrive on, so parallel consumers never wait on the same row. Readers always add up every
-- slot of a post (there are none for a post that never got hot).
CREATE TABLE post_like_slots (
    post_id    BIGINT NOT NULL,
    slot       INT    NOT NULL,
    like_count BIGINT NOT NULL,
    PRIMARY KEY (post_id, slot)
);

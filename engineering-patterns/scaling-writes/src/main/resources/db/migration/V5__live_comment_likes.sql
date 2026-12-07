-- Episode 9: like totals for comments on a live stream, written only by the root merger.
CREATE TABLE live_comment_likes (
    comment_id BIGINT PRIMARY KEY,
    like_count BIGINT NOT NULL
);

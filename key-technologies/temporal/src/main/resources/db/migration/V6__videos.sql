-- Episode 7: published videos.
CREATE TABLE videos (
    video_id     TEXT PRIMARY KEY,
    segments     INT         NOT NULL,
    published_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

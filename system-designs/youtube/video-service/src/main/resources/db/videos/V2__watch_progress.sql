-- Episode 9: where each viewer stopped in each video. Written for every report (per-report) or for the latest of each
-- viewer's reports every flush (write-behind). No foreign key to videos: a report never waits on a key check.

CREATE TABLE watch_progress (
    viewer_id        text             NOT NULL,
    video_id         uuid             NOT NULL,
    session          bigint           NOT NULL,   -- the viewing the position came from (progress_sessions)
    seq              bigint           NOT NULL,   -- its order within that viewing
    position_seconds double precision NOT NULL,
    updated_at       timestamptz      NOT NULL DEFAULT now(),
    PRIMARY KEY (viewer_id, video_id)
);

-- One number per viewing, increasing across every video-service instance: a later viewing's reports win.
CREATE SEQUENCE progress_sessions;

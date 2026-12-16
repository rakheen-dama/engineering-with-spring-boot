-- A video and the parts of its upload. video-service's own database; no other service reads it.

CREATE TABLE videos (
    id          uuid        PRIMARY KEY,
    title       text        NOT NULL,
    status      text        NOT NULL,          -- UPLOADING, COMPLETING, PROCESSING, READY, FAILED, ABANDONED
    size_bytes  bigint      NOT NULL,
    upload_mode text        NOT NULL,          -- single-put | multipart
    part_size   bigint,                        -- multipart only
    upload_id   text,                          -- the storage's multipart upload id (cleared once an abandoned one is aborted)
    media       jsonb,                         -- what processing published (READY only)
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX videos_unfinished ON videos (updated_at) WHERE status IN ('UPLOADING', 'COMPLETING', 'ABANDONED');

-- A part the client reported and the server checked against storage (ListParts). Completing the upload uses this
-- record, not a listing: S3's docs say to keep your own list of part numbers and ETags.
CREATE TABLE upload_parts (
    video_id    uuid    NOT NULL REFERENCES videos (id),
    part_number int     NOT NULL,
    etag        text    NOT NULL,
    size_bytes  bigint  NOT NULL,
    PRIMARY KEY (video_id, part_number)
);

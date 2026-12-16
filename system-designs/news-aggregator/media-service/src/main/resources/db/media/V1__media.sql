-- Every image this service was asked to turn into thumbnails, and what came of it.
CREATE TABLE images (
    article_id      uuid        NOT NULL,
    image_url       text        NOT NULL,   -- the publisher's image; a new image is a new row
    article_version int         NOT NULL,   -- the article version that brought this image
    status          text        NOT NULL,   -- DONE | FAILED
    content_hash    text,                   -- sha256 of the original's bytes
    thumbnails      jsonb,                  -- size -> URL
    attempts        int         NOT NULL,
    error           text,
    updated_at      timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (article_id, image_url)
);

-- Episode 7b's db-blob ❌ option only: the thumbnails' bytes in the database.
CREATE TABLE thumbnail_blobs (
    article_id uuid  NOT NULL,
    size       text  NOT NULL,
    bytes      bytea NOT NULL,
    PRIMARY KEY (article_id, size)
);

CREATE TABLE outbox (
    id          bigserial PRIMARY KEY,
    topic       text        NOT NULL,
    key         text        NOT NULL,
    payload     text        NOT NULL,
    traceparent text,
    created_at  timestamptz NOT NULL DEFAULT now(),
    sent_at     timestamptz
);
CREATE INDEX outbox_unsent ON outbox (id) WHERE sent_at IS NULL;

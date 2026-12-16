-- feed-service's copy of every article: the last version it received from news.articles, and the thumbnails
-- media-service made for its current image. Deep pages (beyond the cached 1,000 per region) are read from here.
CREATE SEQUENCE article_rev;

CREATE TABLE articles (
    id             uuid PRIMARY KEY,
    publisher_id   text        NOT NULL,
    region         text        NOT NULL,
    category       text,
    title          text        NOT NULL,
    summary        text,
    url            text        NOT NULL,   -- the publisher's page: GET /articles/{id} redirects there
    published_at   timestamptz NOT NULL,
    image_url      text,
    thumbnails     jsonb,                  -- size -> URL, once media-service made them for image_url
    version        int         NOT NULL,   -- ingestion's version: an older one is ignored
    rev            bigint      NOT NULL,   -- every change to this row (article or thumbnails): the cache keeps the highest
    updated_at     timestamptz NOT NULL DEFAULT now()
);
-- The feed's order, newest first, ties broken by id: keyset pages walk this index (episode 2).
CREATE INDEX articles_feed ON articles (region, published_at DESC, id DESC);

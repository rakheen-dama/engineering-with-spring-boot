-- The publishers this aggregator collects from, and how it is collecting from each.
CREATE TABLE publishers (
    id               text PRIMARY KEY,
    name             text        NOT NULL,
    region           text        NOT NULL,   -- every article of a publisher goes to this regional feed
    feed_url         text        NOT NULL,
    next_poll_at     timestamptz NOT NULL,   -- due when <= now; claimed by moving it forward (a lease)
    tier             text,                   -- episode 4: HIGH | MEDIUM | LOW, from the items of the last day
    etag             text,                   -- episode 4: sent back as If-None-Match
    last_modified    text,                   -- episode 4: sent back as If-Modified-Since
    last_polled_at   timestamptz,
    -- Episode 5: WebSub. PENDING after a subscription request, ACTIVE once the hub verified it.
    hub_url          text,
    topic_url        text,
    push_state       text,
    push_secret      text,
    subscribe_requested_at timestamptz, -- set while a (re)subscription waits for the hub's verification
    lease_expires_at timestamptz
);
CREATE INDEX publishers_due ON publishers (next_poll_at, id);

-- One row per article, as this service identifies it (episode 6: source_key).
CREATE TABLE articles (
    id             uuid PRIMARY KEY,
    publisher_id   text        NOT NULL REFERENCES publishers (id),
    source_key     text        NOT NULL,   -- per-discovery: the link as seen; canonical: guid, else the clean link
    url            text        NOT NULL,   -- where a click goes
    title          text        NOT NULL,
    summary        text,
    category       text,
    published_at   timestamptz NOT NULL,   -- the publisher's pubDate (one-second resolution)
    image_url      text,
    thumbnails     jsonb,                  -- only the inline ❌ option (episode 7) fills it here
    version        int         NOT NULL,   -- +1 on every change; consumers keep the highest
    discovered_at  timestamptz NOT NULL,   -- when this service first saw it (episode 4's freshness)
    discovered_via text        NOT NULL,   -- poll | push
    updated_at     timestamptz NOT NULL,
    UNIQUE (publisher_id, source_key)
);
CREATE INDEX articles_by_publisher ON articles (publisher_id, published_at);   -- tiers and the internal listing

-- Articles go to Kafka from here, written in the same transaction as the article.
CREATE TABLE outbox (
    id          bigserial PRIMARY KEY,
    topic       text        NOT NULL,
    key         text        NOT NULL,
    payload     text        NOT NULL,
    traceparent text,                   -- the poll's or the push's trace, continued by the relay
    created_at  timestamptz NOT NULL DEFAULT now(),
    sent_at     timestamptz
);
CREATE INDEX outbox_unsent ON outbox (id) WHERE sent_at IS NULL;

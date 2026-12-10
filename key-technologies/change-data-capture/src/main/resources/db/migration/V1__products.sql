-- Episodes 1-5: the product catalog. Postgres is the source of truth; Elasticsearch, the warehouse
-- and the migrated database are all copies of this table.
CREATE TABLE products (
    id         bigserial PRIMARY KEY,
    name       text           NOT NULL,
    price      numeric(10, 2) NOT NULL,
    version    bigint         NOT NULL DEFAULT 1,   -- bumped on every update; the copies use it to order writes
    updated_at timestamptz    NOT NULL DEFAULT now()
);

-- Updates and deletes log the whole old row, not just the key, so a delete event still says which version died.
ALTER TABLE products REPLICA IDENTITY FULL;

-- Episode 2: the poller asks "what changed since my watermark?".
CREATE INDEX products_updated_at ON products (updated_at);
CREATE TABLE sync_watermarks (
    name       text PRIMARY KEY,
    updated_at timestamptz NOT NULL
);

-- Tests: a marker written after the writes under test. Once Debezium has published it, every change that
-- committed before it has been published too (Debezium streams in commit order).
CREATE TABLE cdc_markers (
    id bigserial PRIMARY KEY,
    at timestamptz NOT NULL DEFAULT now()
);

-- Episode 3: Debezium's signal table. Inserting a row here asks the connector for an incremental snapshot.
CREATE TABLE debezium_signal (
    id   text PRIMARY KEY,
    type text NOT NULL,
    data text
);

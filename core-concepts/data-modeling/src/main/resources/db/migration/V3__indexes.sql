-- Episode 3: the shop page, GET /sellers/{id}/listings: a seller's 20 newest listings.
-- The same 200,000 listings (100 sellers, 2,000 each, interleaved in time) in three tables, indexed three ways.

CREATE SCHEMA no_index;
CREATE TABLE no_index.listings (
    id          bigint      PRIMARY KEY,
    seller_id   bigint      NOT NULL,
    title       text        NOT NULL,
    price_cents integer     NOT NULL,
    created_at  timestamptz NOT NULL
);
INSERT INTO no_index.listings (id, seller_id, title, price_cents, created_at)
SELECT n, n % 100 + 1, 'Listing ' || n, 500 + (n * 37) % 20000, timestamptz '2026-01-01 00:00Z' + n * interval '2 minutes'
FROM generate_series(1, 200000) AS n;

-- seller_id: finds the seller's rows, but not in the order the page wants.
CREATE SCHEMA seller_id;
CREATE TABLE seller_id.listings (LIKE no_index.listings INCLUDING ALL);
INSERT INTO seller_id.listings SELECT * FROM no_index.listings;
CREATE INDEX ON seller_id.listings (seller_id);

-- seller_id_created_at: the seller's rows, already newest first. The page reads the first 20 entries and stops.
CREATE SCHEMA seller_id_created_at;
CREATE TABLE seller_id_created_at.listings (LIKE no_index.listings INCLUDING ALL);
INSERT INTO seller_id_created_at.listings SELECT * FROM no_index.listings;
CREATE INDEX ON seller_id_created_at.listings (seller_id, created_at DESC);

ANALYZE no_index.listings, seller_id.listings, seller_id_created_at.listings;

-- Episode 9: Postgres is the source of truth. Elasticsearch holds a search copy.
CREATE TABLE book (
    id      bigserial      PRIMARY KEY,
    title   text           NOT NULL,
    price   numeric(10, 2) NOT NULL,
    version bigint         NOT NULL DEFAULT 1   -- bumped on every change; becomes the external _version
);

-- Written in the same transaction as the book change; a relay copies each row to Elasticsearch, then deletes it.
CREATE TABLE book_outbox (
    id      bigserial      PRIMARY KEY,
    book_id bigint         NOT NULL,
    version bigint         NOT NULL,
    title   text           NOT NULL,
    price   numeric(10, 2) NOT NULL
);

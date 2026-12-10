-- Episode 5: a listing's reviews, embedded in the listing as a document or kept in a table of their own.
-- JSONB stands in for a document database here: a document is stored, and rewritten, as one value.

-- embedded: the listing is one document holding an array of every review it has had.
CREATE SCHEMA embedded;
CREATE TABLE embedded.listings (
    id      bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    title   text   NOT NULL,
    reviews jsonb  NOT NULL DEFAULT '[]'
);

-- referenced: one row per review, pointing at its listing.
CREATE SCHEMA referenced;
CREATE TABLE referenced.listings (
    id    bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    title text   NOT NULL
);
CREATE TABLE referenced.reviews (
    id         bigint   GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    listing_id bigint   NOT NULL REFERENCES referenced.listings (id),
    author     text     NOT NULL,
    rating     smallint NOT NULL CHECK (rating BETWEEN 1 AND 5),
    body       text     NOT NULL
);
CREATE INDEX ON referenced.reviews (listing_id, id);

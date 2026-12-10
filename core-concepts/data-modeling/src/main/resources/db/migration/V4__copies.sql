-- Episode 4: a listing card shows its seller's name. Copy the name into every listing, or store it once?

-- copied_name: each listing carries the seller's name as it was when the listing was written.
CREATE SCHEMA copied_name;
CREATE TABLE copied_name.sellers (
    id   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name text   NOT NULL
);
CREATE TABLE copied_name.listings (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    seller_id   bigint NOT NULL REFERENCES copied_name.sellers (id),
    seller_name text   NOT NULL,
    title       text   NOT NULL
);
CREATE INDEX ON copied_name.listings (seller_id);

-- normalized: the name lives in sellers only; a card joins to it.
CREATE SCHEMA normalized;
CREATE TABLE normalized.sellers (
    id   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name text   NOT NULL
);
CREATE TABLE normalized.listings (
    id        bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    seller_id bigint NOT NULL REFERENCES normalized.sellers (id),
    title     text   NOT NULL
);
CREATE INDEX ON normalized.listings (seller_id);

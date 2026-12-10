-- Episode 2: who keeps the data valid, the application or the database? The same tables twice.

-- app_checks: primary keys only. The application checks everything else before it writes.
CREATE SCHEMA app_checks;

CREATE TABLE app_checks.users (
    id   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name text
);

CREATE TABLE app_checks.listings (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    seller_id   bigint,
    title       text,
    price_cents integer
);

CREATE TABLE app_checks.favourites (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id    bigint,
    listing_id bigint
);
CREATE INDEX ON app_checks.favourites (user_id, listing_id);

CREATE TABLE app_checks.reviews (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    listing_id bigint,
    author_id  bigint,
    body       text
);
CREATE INDEX ON app_checks.reviews (listing_id);

-- db_constraints: the rules are part of the schema, so they hold whoever writes.
CREATE SCHEMA db_constraints;

CREATE TABLE db_constraints.users (
    id   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name text   NOT NULL
);

CREATE TABLE db_constraints.listings (
    id          bigint  GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    seller_id   bigint  NOT NULL REFERENCES db_constraints.users (id),
    title       text    NOT NULL,
    price_cents integer NOT NULL CHECK (price_cents > 0)
);
CREATE INDEX ON db_constraints.listings (seller_id);

-- Many-to-many: one row per (user, listing) pair, and the pair is the key.
CREATE TABLE db_constraints.favourites (
    user_id    bigint NOT NULL REFERENCES db_constraints.users (id),
    listing_id bigint NOT NULL REFERENCES db_constraints.listings (id) ON DELETE CASCADE,
    PRIMARY KEY (user_id, listing_id)
);
CREATE INDEX ON db_constraints.favourites (listing_id);

CREATE TABLE db_constraints.reviews (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    listing_id bigint NOT NULL REFERENCES db_constraints.listings (id) ON DELETE CASCADE,
    author_id  bigint NOT NULL REFERENCES db_constraints.users (id),
    body       text   NOT NULL
);
CREATE INDEX ON db_constraints.reviews (listing_id);
CREATE INDEX ON db_constraints.reviews (author_id);

-- Episode 1: which column identifies a user? The same three tables, keyed two ways.

-- email_key: the email address is the primary key, so every row that points at a user holds the address.
-- ON UPDATE CASCADE lets the address change at all; without it the UPDATE fails with foreign_key_violation.
CREATE SCHEMA email_key;

CREATE TABLE email_key.users (
    email text PRIMARY KEY,
    name  text NOT NULL
);

CREATE TABLE email_key.listings (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    seller_email text   NOT NULL REFERENCES email_key.users (email) ON UPDATE CASCADE,
    title        text   NOT NULL
);
CREATE INDEX ON email_key.listings (seller_email);

CREATE TABLE email_key.reviews (
    id           bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    listing_id   bigint NOT NULL REFERENCES email_key.listings (id),
    author_email text   NOT NULL REFERENCES email_key.users (email) ON UPDATE CASCADE,
    body         text   NOT NULL
);
CREATE INDEX ON email_key.reviews (author_email);

-- surrogate_key: a number the database made up is the key. The email is an ordinary column, still unique.
CREATE SCHEMA surrogate_key;

CREATE TABLE surrogate_key.users (
    id    bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email text   NOT NULL UNIQUE,
    name  text   NOT NULL
);

CREATE TABLE surrogate_key.listings (
    id        bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    seller_id bigint NOT NULL REFERENCES surrogate_key.users (id),
    title     text   NOT NULL
);
CREATE INDEX ON surrogate_key.listings (seller_id);

CREATE TABLE surrogate_key.reviews (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    listing_id bigint NOT NULL REFERENCES surrogate_key.listings (id),
    author_id  bigint NOT NULL REFERENCES surrogate_key.users (id),
    body       text   NOT NULL
);
CREATE INDEX ON surrogate_key.reviews (author_id);

-- The shop's listing that users' reviews are about, in both schemas.
INSERT INTO email_key.users (email, name) VALUES ('shop@example.com', 'The shop');
INSERT INTO email_key.listings (seller_email, title) VALUES ('shop@example.com', 'Reviewed listing');
INSERT INTO surrogate_key.users (email, name) VALUES ('shop@example.com', 'The shop');
INSERT INTO surrogate_key.listings (seller_id, title)
SELECT id, 'Reviewed listing' FROM surrogate_key.users WHERE email = 'shop@example.com';

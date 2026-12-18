-- Thistlewick's one database. Pages are read from product_summaries, products and the newest few reviews; nothing that
-- answers a shopper ever counts the reviews.

CREATE TABLE categories (
    id   smallint PRIMARY KEY,
    slug text NOT NULL UNIQUE,
    name text NOT NULL
);

-- A fixed set. Renaming one would also have to raise the version of every product in it (README, known limits).
INSERT INTO categories (id, slug, name) VALUES
    (1, 'hand-tools',    'Hand tools'),
    (2, 'watering',      'Watering'),
    (3, 'seeds',         'Seeds'),
    (4, 'pots',          'Pots and planters'),
    (5, 'soil-and-feed', 'Soil and feed'),
    (6, 'clothing',      'Gloves and clothing');

CREATE TABLE products (
    id          bigint        GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    sku         text          NOT NULL UNIQUE,                -- so that adding one twice (a lost answer) adds it once
    name        text          NOT NULL,
    description text          NOT NULL,
    price       numeric(7, 2) NOT NULL CHECK (price >= 0.01),
    category_id smallint      NOT NULL REFERENCES categories (id),
    created_at  timestamptz   NOT NULL DEFAULT now()
);

-- What a row of a list shows, plus the version of everything on the product's page. Every change to a product, its
-- price or its reviews locks this row first, so changes to one product happen one after the other. Count and sum, not
-- an average: a review is one addition, however many there are. STORED is written out because Postgres 18 would
-- otherwise compute the column at each read, and a virtual column can't be indexed.
CREATE TABLE product_summaries (
    product_id    bigint        PRIMARY KEY REFERENCES products (id),
    category_id   smallint      NOT NULL REFERENCES categories (id),
    name          text          NOT NULL,
    price         numeric(7, 2) NOT NULL,
    category_name text          NOT NULL,
    rating_sum    bigint        NOT NULL DEFAULT 0,
    review_count  int           NOT NULL DEFAULT 0 CHECK (review_count >= 0),
    avg_rating    numeric(3, 2) NOT NULL GENERATED ALWAYS AS (
        CASE WHEN review_count = 0 THEN 0 ELSE round(rating_sum::numeric / review_count, 2) END) STORED,
    version       bigint        NOT NULL DEFAULT 1,
    CHECK (rating_sum BETWEEN review_count AND 5 * review_count::bigint)
);
CREATE INDEX summaries_by_rating ON product_summaries (category_id, avg_rating DESC, product_id DESC);
CREATE INDEX summaries_by_price ON product_summaries (category_id, price, product_id);

-- One review per shopper and product; sending it again changes it.
CREATE TABLE reviews (
    id         bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    product_id bigint      NOT NULL REFERENCES products (id),
    shopper    text        NOT NULL,
    rating     smallint    NOT NULL CHECK (rating BETWEEN 1 AND 5),
    comment    text        NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    edited_at  timestamptz,
    UNIQUE (product_id, shopper)
);
CREATE INDEX reviews_newest ON reviews (product_id, id DESC);   -- the newest few are read directly, nothing is sorted

-- "The cached page of this product may be older than this version." Written in the same transaction as the change,
-- deleted once every copy in Redis is marked. Normally empty; a row that stays is a change whose mark failed, and every
-- instance looks for those each second. noted_at keeps the time of the oldest change that is still open.
CREATE TABLE pending_refreshes (
    product_id bigint      PRIMARY KEY REFERENCES products (id),
    version    bigint      NOT NULL,
    noted_at   timestamptz NOT NULL DEFAULT clock_timestamp()
);

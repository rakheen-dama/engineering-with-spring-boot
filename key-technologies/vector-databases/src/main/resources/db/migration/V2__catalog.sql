-- Episode 1: a small shop catalogue, embedded for real with all-MiniLM-L6-v2 (CatalogData fills it at startup).
-- `doc` is the same text for keyword search: Postgres full-text search, as in the postgres module's episode 3.
CREATE TABLE catalog (
    id          int PRIMARY KEY,
    kind        text NOT NULL,               -- what the item is (cat bed, office chair, ...): the relevance label
    code        text NOT NULL UNIQUE,        -- the model number printed on the box, e.g. KV-3817
    name        text NOT NULL,
    description text NOT NULL,
    doc         tsvector GENERATED ALWAYS AS (to_tsvector('english', name || ' ' || code || ' ' || description)) STORED,
    embedding   vector(384) NOT NULL         -- of name + code + description
);
CREATE INDEX catalog_doc ON catalog USING gin (doc);

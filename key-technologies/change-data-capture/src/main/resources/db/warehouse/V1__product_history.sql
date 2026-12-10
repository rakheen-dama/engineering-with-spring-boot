-- Episode 4: the analytics copy (a stand-in for Snowflake). One row per product version that the
-- loader saw, plus a tombstone row when a product is deleted. `loaded_by` keeps the two strategies apart.
CREATE TABLE product_history (
    loaded_by  text           NOT NULL,
    product_id bigint         NOT NULL,
    version    bigint         NOT NULL,
    deleted    boolean        NOT NULL,
    name       text           NOT NULL,
    price      numeric(10, 2) NOT NULL,
    loaded_at  timestamptz    NOT NULL DEFAULT now(),
    PRIMARY KEY (loaded_by, product_id, version, deleted)
);

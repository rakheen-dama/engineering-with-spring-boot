-- Episode 5: the database we migrate the catalog onto. Same shape as the source; the JDBC sink connector
-- upserts into it by primary key and deletes on tombstones.
CREATE TABLE products (
    id         bigint PRIMARY KEY,
    name       text           NOT NULL,
    price      numeric(10, 2) NOT NULL,
    version    bigint         NOT NULL,
    updated_at timestamptz    NOT NULL
);

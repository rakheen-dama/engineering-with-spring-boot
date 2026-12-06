CREATE TABLE product_summary (
    product_id    BIGINT PRIMARY KEY REFERENCES product(id),
    name          VARCHAR(200) NOT NULL,
    price         NUMERIC(10, 2) NOT NULL,
    category_name VARCHAR(100) NOT NULL,
    avg_rating    DOUBLE PRECISION NOT NULL DEFAULT 0,
    review_count  INTEGER NOT NULL DEFAULT 0
);

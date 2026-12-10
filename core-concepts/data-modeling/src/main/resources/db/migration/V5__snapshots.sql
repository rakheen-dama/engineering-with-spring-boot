-- Episode 4b: an order line and the price the buyer paid. Here a copy is the right model.

-- live_price: a line points at the product, and its price is looked up when someone asks.
CREATE SCHEMA live_price;
CREATE TABLE live_price.products (
    id          bigint  GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name        text    NOT NULL,
    price_cents integer NOT NULL CHECK (price_cents > 0)
);
CREATE TABLE live_price.orders (
    id        bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    placed_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE live_price.order_lines (
    order_id   bigint  NOT NULL REFERENCES live_price.orders (id),
    product_id bigint  NOT NULL REFERENCES live_price.products (id),
    quantity   integer NOT NULL CHECK (quantity > 0),
    PRIMARY KEY (order_id, product_id)
);

-- snapshot_price: a line also records the unit price at the moment of the order. A fact about that moment,
-- so it is copied on purpose and never updated.
CREATE SCHEMA snapshot_price;
CREATE TABLE snapshot_price.products (
    id          bigint  GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name        text    NOT NULL,
    price_cents integer NOT NULL CHECK (price_cents > 0)
);
CREATE TABLE snapshot_price.orders (
    id        bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    placed_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE snapshot_price.order_lines (
    order_id         bigint  NOT NULL REFERENCES snapshot_price.orders (id),
    product_id       bigint  NOT NULL REFERENCES snapshot_price.products (id),
    quantity         integer NOT NULL CHECK (quantity > 0),
    unit_price_cents integer NOT NULL CHECK (unit_price_cents > 0),
    PRIMARY KEY (order_id, product_id)
);

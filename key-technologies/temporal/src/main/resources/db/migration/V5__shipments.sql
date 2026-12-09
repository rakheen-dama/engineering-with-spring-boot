-- Episode 6: where each order was actually shipped.
CREATE TABLE shipments (
    order_id   TEXT PRIMARY KEY,
    address    TEXT        NOT NULL,
    shipped_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Episode 5: the carrier's record of delivered parcels (what its API would answer).
CREATE TABLE carrier_deliveries (
    order_id     TEXT PRIMARY KEY,
    delivered_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

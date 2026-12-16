-- webhook-service's tables.
CREATE TABLE endpoints (
    id          text PRIMARY KEY,
    merchant_id text NOT NULL,
    url         text NOT NULL,
    secret      text NOT NULL,         -- whsec_...: signs every delivery; shown to the merchant once
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX endpoints_merchant ON endpoints (merchant_id);

-- One row per event per endpoint, until delivered or given up. (event_id, endpoint_id) is unique: a change read
-- twice from the stream makes one delivery.
CREATE TABLE deliveries (
    id          bigserial PRIMARY KEY,
    event_id    text NOT NULL,
    endpoint_id text NOT NULL REFERENCES endpoints,
    type        text NOT NULL,
    payload     text NOT NULL,
    status      text NOT NULL,         -- pending | delivered | failed
    attempts    int NOT NULL DEFAULT 0,
    next_at     timestamptz NOT NULL,
    last_error  text,
    traceparent text,
    created_at  timestamptz NOT NULL DEFAULT now(),
    delivered_at timestamptz,
    UNIQUE (event_id, endpoint_id)
);
CREATE INDEX deliveries_due ON deliveries (next_at) WHERE status = 'pending';

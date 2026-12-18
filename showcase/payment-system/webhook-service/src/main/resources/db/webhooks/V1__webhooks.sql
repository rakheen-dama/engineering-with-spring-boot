-- Where merchants want to be told. Deleted ones stay, without their secret, as long as the delivery log names them.
CREATE TABLE endpoints (
    id                text PRIMARY KEY,
    merchant_id       text        NOT NULL,
    url               text        NOT NULL,
    secret_ciphertext bytea,                  -- AES-GCM (SecretBox); null once deleted
    secret_nonce      bytea,
    created_at        timestamptz NOT NULL DEFAULT now(),
    deleted_at        timestamptz,
    CHECK (deleted_at IS NOT NULL OR secret_ciphertext IS NOT NULL AND secret_nonce IS NOT NULL)
);
CREATE UNIQUE INDEX endpoints_once_per_url ON endpoints (merchant_id, url) WHERE deleted_at IS NULL;

-- Every event made from the change stream, with or without an endpoint to send it to. Written in the same transaction
-- as its deliveries, so a row here means "this change was dealt with": reading the change again does nothing.
CREATE TABLE events (
    id             text PRIMARY KEY,          -- evt_..., computed from the change (contracts/events.md)
    merchant_id    text        NOT NULL,
    payment_intent text        NOT NULL,
    type           text        NOT NULL,
    payload        text        NOT NULL,      -- the body of every attempt, byte for byte
    traceparent    text,                      -- the payment's trace; never sent
    received_at    timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX events_by_payment ON events (payment_intent);
CREATE INDEX events_by_age ON events (received_at);

-- One per event and endpoint: the queue the workers take from, and the merchant's delivery log.
CREATE TABLE deliveries (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id        text        NOT NULL REFERENCES events,
    endpoint_id     text        NOT NULL REFERENCES endpoints,
    merchant_id     text        NOT NULL,
    status          text        NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'delivered', 'failed')),
    attempts        int         NOT NULL DEFAULT 0,      -- counted when claimed; also says whose claim is the current one
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    lease_until     timestamptz,                         -- set while an attempt is under way
    last_error      text,
    created_at      timestamptz NOT NULL DEFAULT now(),
    finished_at     timestamptz,
    UNIQUE (event_id, endpoint_id)
);
CREATE INDEX deliveries_due ON deliveries (next_attempt_at) WHERE status = 'pending' AND lease_until IS NULL;
CREATE INDEX deliveries_under_way ON deliveries (lease_until) WHERE status = 'pending' AND lease_until IS NOT NULL;
CREATE INDEX deliveries_by_merchant ON deliveries (merchant_id, id);
CREATE INDEX deliveries_by_endpoint ON deliveries (endpoint_id, id);
CREATE INDEX deliveries_finished ON deliveries (finished_at) WHERE finished_at IS NOT NULL;

CREATE TABLE delivery_attempts (
    delivery_id bigint      NOT NULL REFERENCES deliveries ON DELETE CASCADE,
    number      int         NOT NULL,
    at          timestamptz NOT NULL,
    duration_ms int         NOT NULL,
    status_code int,                          -- null: no answer
    error       text,
    PRIMARY KEY (delivery_id, number)
);

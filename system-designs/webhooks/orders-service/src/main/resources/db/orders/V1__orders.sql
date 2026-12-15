CREATE TABLE orders (
    id           uuid PRIMARY KEY,
    account_id   text        NOT NULL,   -- the merchant: events go only to this account's endpoints
    amount_cents bigint      NOT NULL,
    status       text        NOT NULL,   -- CREATED -> PAID -> SHIPPED
    version      int         NOT NULL,   -- +1 on every change; sent in each event (episode 8)
    created_at   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX orders_by_account ON orders (account_id, created_at);

-- Episode 2: events written in the order's own transaction, sent to Kafka by the relay.
CREATE TABLE outbox (
    id          bigserial PRIMARY KEY,
    topic       text        NOT NULL,
    key         text        NOT NULL,
    payload     text        NOT NULL,   -- the event JSON, byte for byte what subscribers will receive
    traceparent text,                   -- the request's trace, continued by the relay
    created_at  timestamptz NOT NULL DEFAULT now(),
    sent_at     timestamptz
);
CREATE INDEX outbox_unsent ON outbox (id) WHERE sent_at IS NULL;

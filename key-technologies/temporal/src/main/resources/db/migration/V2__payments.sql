-- Episode 3: each row is money taken from a customer.
CREATE TABLE payments (
    id              BIGSERIAL PRIMARY KEY,
    order_id        TEXT        NOT NULL,
    amount_cents    BIGINT      NOT NULL,
    idempotency_key TEXT UNIQUE,            -- only the idempotent strategy sets it
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX payments_order ON payments (order_id);

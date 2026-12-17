CREATE TABLE endpoints (
    id          uuid PRIMARY KEY,
    account_id  text        NOT NULL,   -- the merchant that owns the endpoint
    url         text        NOT NULL,
    event_types text[]      NOT NULL,   -- e.g. {order.created, order.paid}
    status      text        NOT NULL,   -- PENDING_VERIFICATION | ACTIVE | DISABLED
    version     bigint      NOT NULL,   -- +1 on every change: the copy in delivery-service keeps the highest
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX endpoints_by_account ON endpoints (account_id);

-- Signing secrets. Normally one, with expires_at null. During an overlapping rotation (episode 9b), two.
CREATE TABLE endpoint_secrets (
    endpoint_id uuid        NOT NULL REFERENCES endpoints,
    secret      text        NOT NULL,   -- whsec_<base64>; a real system would keep these in a secrets manager
    created_at  timestamptz NOT NULL DEFAULT clock_timestamp(),
    expires_at  timestamptz
);
CREATE INDEX endpoint_secrets_by_endpoint ON endpoint_secrets (endpoint_id);

CREATE TABLE outbox (
    id          bigserial PRIMARY KEY,
    topic       text        NOT NULL,
    key         text        NOT NULL,
    payload     text        NOT NULL,
    traceparent text,
    created_at  timestamptz NOT NULL DEFAULT now(),
    sent_at     timestamptz
);
CREATE INDEX outbox_unsent ON outbox (id) WHERE sent_at IS NULL;

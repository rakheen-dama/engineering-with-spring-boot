-- delivery-service's copy of the endpoints, from webhook.subscriptions. Stale by the copy's lag (well under 1 s).
CREATE TABLE endpoint_replica (
    id          uuid PRIMARY KEY,
    account_id  text        NOT NULL,
    url         text        NOT NULL,
    event_types text[]      NOT NULL,
    status      text        NOT NULL,
    version     bigint      NOT NULL,   -- an older snapshot never overwrites a newer one
    secrets     jsonb       NOT NULL,   -- [{value, expiresAt}]
    updated_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX endpoint_replica_by_account ON endpoint_replica (account_id) WHERE status = 'ACTIVE';

-- Every event received, byte for byte: what is signed and sent, and what a replay sends again.
CREATE TABLE events (
    id          text PRIMARY KEY,       -- the event id: webhook-id on every attempt
    account_id  text        NOT NULL,
    type        text        NOT NULL,
    subject     text,                   -- what it is about (data.orderId): finds an order's deliveries
    occurred_at timestamptz,            -- the event's own timestamp (the producer's clock)
    payload     text        NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX events_by_subject ON events (account_id, subject);

-- One row per (event, endpoint): the queue between fan-out and the workers, and the delivery log.
CREATE TABLE deliveries (
    id              bigserial PRIMARY KEY,
    event_id        text        NOT NULL REFERENCES events,
    endpoint_id     uuid        NOT NULL,
    account_id      text        NOT NULL,
    status          text        NOT NULL,   -- PENDING | IN_FLIGHT | DELIVERED | DEAD | CANCELLED
    attempts        int         NOT NULL DEFAULT 0,      -- the retry budget used: a replay starts it again
    claim           bigint      NOT NULL DEFAULT 0,      -- +1 on every claim, never reset: who owns the delivery
    next_attempt_at timestamptz NOT NULL DEFAULT now(),
    lease_until     timestamptz,            -- IN_FLIGHT: claimed until; afterwards another worker may take it
    traceparent     text,                   -- the event's trace, continued by the first attempt
    created_at      timestamptz NOT NULL DEFAULT now(),
    finished_at     timestamptz,
    UNIQUE (event_id, endpoint_id)          -- an event redelivered by Kafka or the relay fans out once
);
CREATE INDEX deliveries_due ON deliveries (next_attempt_at) WHERE status = 'PENDING';
CREATE INDEX deliveries_in_flight ON deliveries (endpoint_id, lease_until) WHERE status = 'IN_FLIGHT';
CREATE INDEX deliveries_by_account ON deliveries (account_id, id);
CREATE INDEX deliveries_by_account_status ON deliveries (account_id, status, id);
CREATE INDEX deliveries_by_endpoint ON deliveries (endpoint_id, status);
CREATE INDEX deliveries_finished ON deliveries (finished_at) WHERE finished_at IS NOT NULL;

CREATE TABLE attempts (
    id              bigserial PRIMARY KEY,
    delivery_id     bigint      NOT NULL REFERENCES deliveries,
    attempt         int         NOT NULL,
    started_at      timestamptz NOT NULL,
    duration_ms     int         NOT NULL,
    status_code     int,                    -- null: no response (timeout, refused, blocked)
    error           text,
    response_body   text,                   -- the first bytes, for the merchant's delivery log
    next_attempt_at timestamptz             -- when the retry was scheduled for; null when there is none
);
CREATE INDEX attempts_by_delivery ON attempts (delivery_id);

-- Per endpoint: the circuit breaker and "gone" (it answered 410).
CREATE TABLE endpoint_health (
    endpoint_id          uuid PRIMARY KEY,
    consecutive_failures int         NOT NULL DEFAULT 0,
    open_until           timestamptz,       -- set once failures reach the threshold; one probe after it passes
    gone                 boolean     NOT NULL DEFAULT false
);

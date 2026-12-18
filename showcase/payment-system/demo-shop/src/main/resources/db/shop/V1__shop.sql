-- The demo shop's own database: its orders, what it sent to Copperbell and what it received.

CREATE TABLE orders (
    id              text PRIMARY KEY,                    -- ord_...
    payment_intent  text NOT NULL UNIQUE,                -- pi_..., Copperbell's
    amount          bigint NOT NULL,
    currency        text NOT NULL,
    status          text NOT NULL CHECK (status IN ('awaiting_card', 'processing', 'declined', 'paid')),
    decline_code    text,
    attempt_key     text,                                -- the idempotency key of the latest attempt to pay
    attempt_started timestamptz,
    created_at      timestamptz NOT NULL DEFAULT now()
);

-- Every charge this server sent, resent ones too: one row per request.
CREATE TABLE charges (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    payment_intent  text NOT NULL REFERENCES orders (payment_intent),
    at              timestamptz NOT NULL DEFAULT now(),
    method          text NOT NULL,
    path            text NOT NULL,
    idempotency_key text NOT NULL,
    body            text NOT NULL,                       -- byte for byte
    ended_at        timestamptz,                         -- null: still waiting, or this process died waiting
    answer          int                                  -- the HTTP status; null: none came
);
CREATE INDEX charges_intent ON charges (payment_intent, id);

-- The webhook endpoint Copperbell knows this shop by, with the secret it showed once.
CREATE TABLE webhook_endpoint (
    id          text PRIMARY KEY,                        -- we_...
    url         text NOT NULL,
    secret      text NOT NULL,
    only_one    boolean NOT NULL DEFAULT true UNIQUE CHECK (only_one)
);

-- Events acted on. Copperbell delivers at least once; a second delivery finds its id here.
CREATE TABLE accepted_events (
    id          text PRIMARY KEY,                        -- evt_...
    accepted_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE webhook_calls (
    id             bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    at             timestamptz NOT NULL DEFAULT now(),
    event_id       text NOT NULL,
    type           text NOT NULL,
    payment_intent text NOT NULL,
    verified       boolean NOT NULL,
    repeat         boolean NOT NULL,
    answered       int NOT NULL
);
CREATE INDEX webhook_calls_intent ON webhook_calls (payment_intent, id);

-- Everything anyone sent this server, as a request log keeps it: a card number would be in here if the shop ever got one.
CREATE TABLE requests (
    id      bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    at      timestamptz NOT NULL,
    method  text NOT NULL,
    path    text NOT NULL,
    headers text NOT NULL,                               -- JSON
    body    text NOT NULL
);
CREATE INDEX requests_at ON requests (at);

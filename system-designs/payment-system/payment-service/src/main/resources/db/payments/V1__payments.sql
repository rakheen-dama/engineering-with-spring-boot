-- payment-service's tables. Amounts are in the currency's minor unit (cents), as Stripe's API takes them.

CREATE TABLE merchants (
    id                text PRIMARY KEY,
    name              text NOT NULL,
    publishable_key   text NOT NULL UNIQUE,   -- pk_...: identifies the merchant; safe in a browser
    -- sk_...: request signing (episode 2) needs the secret itself, not a hash of it. A real system keeps it in a KMS
    -- or HSM; here it's a column, so the lesson stays on what the gateway checks.
    secret_key        text NOT NULL,
    secret_key_sha256 text NOT NULL UNIQUE,   -- what an API-key lookup uses: the key never needs to be compared as is
    created_at        timestamptz NOT NULL DEFAULT now()
);

-- requires_payment_method -> processing -> succeeded (a failed attempt goes back to requires_payment_method).
CREATE TABLE payment_intents (
    id          text PRIMARY KEY,
    merchant_id text NOT NULL REFERENCES merchants,
    amount      bigint NOT NULL CHECK (amount > 0),
    currency    text NOT NULL,
    description text,
    status      text NOT NULL,
    last_error  text,
    traceparent text,                      -- the trace of the request that made the latest change
    created_at  timestamptz NOT NULL,
    updated_at  timestamptz NOT NULL
);

-- One row per attempt to move money for an intent (here, charges only). pending -> succeeded | failed | unknown.
CREATE TABLE transactions (
    id                text PRIMARY KEY,          -- also the reference the network knows the authorization by
    payment_intent_id text NOT NULL REFERENCES payment_intents,
    merchant_id       text NOT NULL,
    type              text NOT NULL DEFAULT 'charge',
    amount            bigint NOT NULL,
    currency          text NOT NULL,
    status            text NOT NULL,
    card_token        text,                      -- card-vault's token; never the card number
    card_last4        text,
    auth_code         text,
    decline_code      text,
    resolved_by       text,                      -- network | inquiry | reversal | settlement | operator
    traceparent       text,                      -- the charge's trace, continued by whoever acts on this row later
    created_at        timestamptz NOT NULL,
    updated_at        timestamptz NOT NULL
);
CREATE INDEX transactions_intent ON transactions (payment_intent_id);

-- Episode 4: a key a merchant sends with a POST, and what it created. A retry with the same key gets that resource
-- back as it is now; the same key with a different request is refused.
CREATE TABLE idempotency_keys (
    merchant_id  text NOT NULL,
    key          text NOT NULL,
    request_hash text NOT NULL,
    resource_id  text NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (merchant_id, key)
);

-- Episode 6's ❌ option: history written by the application, in the same transaction as each change it makes.
CREATE TABLE audit_log (
    id                bigserial PRIMARY KEY,
    payment_intent_id text NOT NULL,
    entity            text NOT NULL,              -- payment_intent | transaction
    entity_id         text NOT NULL,
    status            text NOT NULL,
    changed_at        timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX audit_log_intent ON audit_log (payment_intent_id, id);

-- The change stream (Debezium, episode 6 onwards). FULL: every update carries the whole old row as "before", not
-- just the primary key, which an audit trail wants (at the cost of more WAL per update).
ALTER TABLE payment_intents REPLICA IDENTITY FULL;
ALTER TABLE transactions REPLICA IDENTITY FULL;
-- Created here, by the tables' owner, so Debezium's user needs no ownership (publication.autocreate.mode=disabled).
CREATE PUBLICATION payments FOR TABLE payment_intents, transactions;
GRANT SELECT ON payment_intents, transactions TO payments_cdc;   -- the snapshot reads them

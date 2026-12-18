-- payment-service's tables. payment_intents and transactions are also a contract: their columns are the change
-- stream's fields (contracts/events/payment-change.schema.json), so a column of theirs is added, never renamed.
-- Amounts are in the currency's minor unit (cents).

CREATE TABLE merchants (
    id                    text PRIMARY KEY,              -- m_...
    name                  text NOT NULL,
    publishable_key       text NOT NULL UNIQUE,          -- pk_...: names the merchant; safe in a browser
    -- The key its requests are signed with. Checking a signature needs the key itself, so it can't be hashed; it is
    -- encrypted (AES-GCM, PAYMENTS_SECRETS_KEY) with its own nonce.
    secret_key_ciphertext bytea NOT NULL,
    secret_key_nonce      bytea NOT NULL,
    created_at            timestamptz NOT NULL DEFAULT now()
);

-- requires_payment_method -> processing -> succeeded; a failed attempt goes back to requires_payment_method, and one
-- that awaits a card can be canceled.
CREATE TABLE payment_intents (
    id          text PRIMARY KEY,                        -- pi_...
    merchant_id text NOT NULL REFERENCES merchants,
    amount      bigint NOT NULL CHECK (amount BETWEEN 1 AND 99999999),
    currency    text NOT NULL CHECK (currency IN ('usd', 'eur', 'gbp')),
    description text,
    status      text NOT NULL CHECK (status IN ('requires_payment_method', 'processing', 'succeeded', 'canceled')),
    last_error  text,                                    -- the last attempt's decline code
    traceparent text,                                    -- the trace of the request that made the latest change
    created_at  timestamptz NOT NULL,
    updated_at  timestamptz NOT NULL
);
CREATE INDEX payment_intents_page ON payment_intents (merchant_id, created_at DESC, id DESC);
CREATE INDEX payment_intents_page_by_status ON payment_intents (merchant_id, status, created_at DESC, id DESC);

-- One row per attempt to charge an intent's card. pending -> succeeded | failed | unknown; unknown -> succeeded | failed.
CREATE TABLE transactions (
    id                text PRIMARY KEY,                  -- tx_...: also the reference the card network knows it by
    payment_intent_id text NOT NULL REFERENCES payment_intents,
    merchant_id       text NOT NULL,
    type              text NOT NULL DEFAULT 'charge',
    amount            bigint NOT NULL,
    currency          text NOT NULL,
    status            text NOT NULL CHECK (status IN ('pending', 'succeeded', 'failed', 'unknown')),
    card_token        text NOT NULL,                     -- card-vault's token; never the card number
    card_last4        text,                              -- from the vault's answer, so null while pending
    card_brand        text,
    card_erased_ms    integer,                           -- how long after the network's answer the vault erased the number
    auth_code         text,
    decline_code      text,
    unknown_reason    text,                              -- no_answer | abandoned: why it is, or once was, unknown
    resolved_by       text,                              -- network | vault | inquiry | settlement; null while open
    traceparent       text,                              -- the charge's trace, continued by whoever settles it later
    created_at        timestamptz NOT NULL,
    updated_at        timestamptz NOT NULL
);
CREATE INDEX transactions_intent ON transactions (payment_intent_id, created_at);
CREATE INDEX transactions_pending ON transactions (created_at) WHERE status = 'pending';   -- the abandoned-charge sweep
-- The last line of defence behind the conditional claim: one open or successful attempt per intent, whatever the code does.
CREATE UNIQUE INDEX transactions_one_live_attempt ON transactions (payment_intent_id) WHERE status <> 'failed';

-- A key a merchant sent with a POST, and what that request created: claimed in the transaction that creates it.
CREATE TABLE idempotency_keys (
    merchant_id  text NOT NULL,
    key          text NOT NULL,
    request_hash text NOT NULL,                          -- SHA-256 of "METHOD path\n" + the body
    resource_id  text NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now(),
    replays      int NOT NULL DEFAULT 0,                 -- retries answered from this key, and the last one
    replayed_at  timestamptz,
    PRIMARY KEY (merchant_id, key)
);
CREATE INDEX idempotency_keys_created ON idempotency_keys (created_at);   -- deleted after PAYMENTS_IDEMPOTENCY_RETENTION

-- ── The change stream (Debezium) ────────────────────────────────────────────────────────────────────────────────
-- FULL: every update carries the whole old row as "before", which an audit trail wants (at the cost of more WAL).
ALTER TABLE payment_intents REPLICA IDENTITY FULL;
ALTER TABLE transactions REPLICA IDENTITY FULL;

-- One row Debezium updates with every heartbeat. The WAL is shared by every database on the server, and the slot only
-- moves on when Debezium confirms a change in this one: while payments are quiet and other services write, it would
-- otherwise hold all of their WAL. In the publication, but not in the connector's table list, so no topic gets it.
CREATE TABLE cdc_heartbeat (
    id int PRIMARY KEY,
    at timestamptz NOT NULL
);
INSERT INTO cdc_heartbeat VALUES (1, now());

-- Created here, by the tables' owner, so Debezium's user owns nothing (publication.autocreate.mode=disabled).
CREATE PUBLICATION payments FOR TABLE payment_intents, transactions, cdc_heartbeat;
GRANT SELECT ON payment_intents, transactions TO payments_cdc;   -- the snapshot reads them
GRANT SELECT, UPDATE ON cdc_heartbeat TO payments_cdc;           -- its only write

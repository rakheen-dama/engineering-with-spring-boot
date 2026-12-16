-- reconciliation-service's tables. Everything here comes from payment-service's change stream or from the network.

-- The audit history: one row per committed change of a payment_intents or transactions row, as Debezium read it from
-- payment-service's write-ahead log. Append-only: a trigger refuses UPDATE and DELETE (removing it takes DDL, which
-- shows up in review). (entity, entity_id, lsn) is unique, so a change delivered twice is stored once.
CREATE TABLE history (
    payment_intent_id text NOT NULL,
    merchant_id       text NOT NULL,
    entity            text NOT NULL,          -- payment_intent | transaction
    entity_id         text NOT NULL,
    op                text NOT NULL,          -- c (insert) | u (update) | d (delete) | r (snapshot read)
    status            text,
    lsn               bigint NOT NULL,        -- the change's position in the WAL: the order things happened in
    committed_at      timestamptz NOT NULL,
    after             jsonb,
    PRIMARY KEY (entity, entity_id, lsn)
);
CREATE INDEX history_intent ON history (payment_intent_id, lsn);

CREATE FUNCTION history_is_append_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'history is append-only: % refused', TG_OP;
END $$;
CREATE TRIGGER history_append_only BEFORE UPDATE OR DELETE ON history
    FOR EACH ROW EXECUTE FUNCTION history_is_append_only();

-- Our copy of payment-service's transactions, newest change wins (by lsn). Stale by the stream's lag.
CREATE TABLE transactions (
    id                text PRIMARY KEY,
    payment_intent_id text NOT NULL,
    merchant_id       text NOT NULL,
    amount            bigint NOT NULL,
    currency          text NOT NULL,
    status            text NOT NULL,
    created_at        timestamptz NOT NULL,
    traceparent       text,
    lsn               bigint NOT NULL
);
CREATE INDEX transactions_created ON transactions (created_at);

-- Episode 7: a transaction whose outcome is unknown, and our questions to the network about it.
CREATE TABLE inquiries (
    transaction_id text PRIMARY KEY,
    state          text NOT NULL,             -- open | resolved | gave_up
    attempts       int NOT NULL DEFAULT 0,
    next_at        timestamptz NOT NULL,
    result         text,
    traceparent    text
);
CREATE INDEX inquiries_due ON inquiries (next_at) WHERE state = 'open';

-- Episode 8: settlement files as the network sent them, each run, and what didn't match.
CREATE TABLE settlement_lines (
    settlement_date date NOT NULL,
    reference       text NOT NULL,
    order_id        text,
    amount          bigint NOT NULL,
    currency        text NOT NULL,
    auth_code       text,
    PRIMARY KEY (settlement_date, reference)
);

CREATE TABLE settlement_runs (
    id              bigserial PRIMARY KEY,
    settlement_date date NOT NULL,
    cutoff          timestamptz NOT NULL,
    ran_at          timestamptz NOT NULL DEFAULT now(),
    lines           int NOT NULL,
    matched         int NOT NULL,
    resolved        int NOT NULL,
    discrepancies   int NOT NULL
);

-- What reconciliation found and could not settle itself: for a person to act on (a refund, a correction).
CREATE TABLE discrepancies (
    id              bigserial PRIMARY KEY,
    run_id          bigint REFERENCES settlement_runs,   -- null: found by an inquiry
    reference       text NOT NULL,
    -- unknown_reference | charged_but_failed | missing_at_network | amount_mismatch | settled_differently
    kind            text NOT NULL,
    ours            text,
    theirs          text,
    created_at      timestamptz NOT NULL DEFAULT now()
);

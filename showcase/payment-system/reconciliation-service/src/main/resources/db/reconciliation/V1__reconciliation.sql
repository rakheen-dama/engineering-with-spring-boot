-- reconciliation-service's tables: what it makes of payment-service's change stream and of what the card network says.
-- Amounts are in the currency's minor unit (cents). The service's user owns these tables, so the rights it must not
-- have are taken from it here, and triggers refuse the same to everyone else.

CREATE FUNCTION append_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% is append-only: % refused', TG_TABLE_NAME, TG_OP;
END $$;

-- ── The change stream ───────────────────────────────────────────────────────────────────────────────────────────
-- One row per committed change of a payment_intents or transactions row. A change is known by (entity, entity_id, lsn),
-- so one that is delivered again is already here.
CREATE TABLE history (
    entity            text NOT NULL CHECK (entity IN ('payment_intent', 'transaction')),
    entity_id         text NOT NULL,
    lsn               bigint NOT NULL,                 -- its position in payment-service's write-ahead log
    payment_intent_id text NOT NULL,
    merchant_id       text NOT NULL,
    op                text NOT NULL CHECK (op IN ('c', 'u', 'd', 'r')),
    status            text,                            -- null for a delete
    after             jsonb,                           -- the whole row after the change; null for a delete
    committed_at      timestamptz NOT NULL,
    recorded_at       timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (entity, entity_id, lsn)
);
CREATE INDEX history_payment ON history (payment_intent_id, lsn);
CREATE TRIGGER history_append_only BEFORE UPDATE OR DELETE OR TRUNCATE ON history
    FOR EACH STATEMENT EXECUTE FUNCTION append_only();
REVOKE UPDATE, DELETE, TRUNCATE ON history FROM CURRENT_USER;

-- Our copy of payment-service's charges: the newest change wins. Behind by the stream's lag, so payment-service is
-- asked before a charge is settled or called a discrepancy.
CREATE TABLE charges (
    reference         text PRIMARY KEY,                -- tx_...: the reference the card network knows it by
    payment_intent_id text NOT NULL,
    merchant_id       text NOT NULL,
    amount            bigint NOT NULL,
    currency          text NOT NULL,
    status            text NOT NULL,
    traceparent       text,                            -- the charge's trace, continued by whatever settles it here
    created_at        timestamptz NOT NULL,
    lsn               bigint NOT NULL
);
CREATE INDEX charges_created ON charges (created_at);
CREATE INDEX charges_payment ON charges (payment_intent_id);

-- Records of the stream that can't be used, kept for a person while the partition moves on.
CREATE TABLE unusable_records (
    topic        text NOT NULL,
    kafka_partition int NOT NULL,
    kafka_offset bigint NOT NULL,
    record_key   bytea,
    record_value bytea,                                -- bytes: it may be anything, a NUL character included
    error        text NOT NULL,
    seen_at      timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (topic, kafka_partition, kafka_offset)
);

-- ── Inquiries ───────────────────────────────────────────────────────────────────────────────────────────────────
-- A charge whose outcome is unknown, and our questions to the card network about it. attempts is counted when a try is
-- claimed, so a process that dies in one has used it up, and it tells a late worker that its claim is no longer its.
CREATE TABLE inquiries (
    id                bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    reference         text NOT NULL UNIQUE,
    payment_intent_id text NOT NULL,
    merchant_id       text NOT NULL,
    amount            bigint NOT NULL,
    currency          text NOT NULL,
    traceparent       text,
    state             text NOT NULL DEFAULT 'open' CHECK (state IN ('open', 'resolved', 'gave_up')),
    attempts          int NOT NULL DEFAULT 0,
    next_at           timestamptz NOT NULL,
    leased_until      timestamptz,                     -- an instance is on it until then
    result            text,
    opened_at         timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX inquiries_due ON inquiries (next_at) WHERE state = 'open';
CREATE INDEX inquiries_payment ON inquiries (payment_intent_id);

-- ── Settlement ──────────────────────────────────────────────────────────────────────────────────────────────────
CREATE TABLE settlement_runs (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    settlement_date date NOT NULL,
    state           text NOT NULL DEFAULT 'running' CHECK (state IN ('running', 'done', 'failed')),
    started_by      text NOT NULL,
    started_at      timestamptz NOT NULL DEFAULT now(),
    alive_at        timestamptz NOT NULL DEFAULT now(), -- moved while it works; too old: its process died
    finished_at     timestamptz,
    cutoff          timestamptz,
    lines           int,
    matched         int,
    resolved        int,
    discrepancies   int,
    error           text
);
CREATE UNIQUE INDEX settlement_runs_one_at_a_time ON settlement_runs (settlement_date) WHERE state = 'running';

-- The lines of the network's files, as each file last had them.
CREATE TABLE settlement_lines (
    settlement_date date NOT NULL,
    reference       text NOT NULL,
    order_id        text,
    merchant_id     text,
    amount          bigint NOT NULL,
    currency        text NOT NULL,
    auth_code       text,
    approved_at     timestamptz,
    PRIMARY KEY (settlement_date, reference)
);
CREATE INDEX settlement_lines_reference ON settlement_lines (reference);

-- Where the network's records and ours disagree: one row per reference and kind, however often it is seen.
CREATE TABLE discrepancies (
    id                bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    reference         text NOT NULL,
    kind              text NOT NULL CHECK (kind IN ('missing_at_network', 'amount_mismatch', 'unknown_reference',
                                                    'charged_but_failed', 'settled_differently')),
    payment_intent_id text,
    merchant_id       text,
    ours_status       text,                            -- null: no such charge of ours
    ours_amount       bigint,
    ours_currency     text,
    theirs_status     text,                            -- null: the network doesn't list it
    theirs_amount     bigint,
    theirs_currency   text,
    first_seen_at     timestamptz NOT NULL DEFAULT now(),
    last_seen_at      timestamptz NOT NULL DEFAULT now(),
    closed_at         timestamptz,
    closed_because    text CHECK (closed_because IN ('found_in_a_later_file', 'agrees_now')),
    review_note       text,
    reviewed_by       text,
    reviewed_at       timestamptz,
    UNIQUE (reference, kind),
    CHECK ((closed_at IS NULL) = (closed_because IS NULL))
);

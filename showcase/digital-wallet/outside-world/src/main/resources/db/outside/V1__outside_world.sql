-- NOT Pennywell's: what the outside world knows. It survives a restart, or the books could never agree again.

-- What the payment network was asked to charge, by the caller's key. amount is what it did charge.
CREATE TABLE charges (
    seq             bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    id              text        NOT NULL UNIQUE,                 -- ch_...
    idempotency_key text        NOT NULL UNIQUE,                 -- one key makes one, however many requests carry it
    reference       text        NOT NULL,                        -- the caller's name for it
    payment_method  text        NOT NULL,
    asked           bigint      NOT NULL CHECK (asked > 0),      -- cents
    amount          bigint      NOT NULL CHECK (amount > 0),
    status          text        NOT NULL DEFAULT 'processing',
    failure_code    text,
    traceparent     text,                                        -- of the request, for what happens later
    created_at      timestamptz NOT NULL DEFAULT now(),
    settles_at      timestamptz NOT NULL,
    settled_at      timestamptz
);
CREATE INDEX charges_reference ON charges (reference);
CREATE INDEX charges_under_way ON charges (settles_at) WHERE status = 'processing';

-- The same for money paid out to banks: po_...
CREATE TABLE payouts (LIKE charges INCLUDING ALL);
ALTER TABLE charges ADD CHECK (status IN ('processing', 'succeeded', 'failed'));
ALTER TABLE payouts ADD CHECK (status IN ('processing', 'paid', 'failed', 'returned'));

-- What the network tells Pennywell, written with the change it is about.
CREATE TABLE events (
    seq             bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    id              text        NOT NULL UNIQUE,                 -- evt_...
    type            text        NOT NULL,
    reference       text        NOT NULL,
    body            text        NOT NULL,                        -- of every try, byte for byte; each is signed anew
    state           text        NOT NULL CHECK (state IN ('waiting', 'delivered', 'lost', 'given_up')),
    attempts        int         NOT NULL DEFAULT 0,              -- counted when a try begins; says which try is the newest
    next_attempt_at timestamptz NOT NULL DEFAULT now(),          -- during a try: when it counts as failed
    traceparent     text,
    created_at      timestamptz NOT NULL DEFAULT now(),
    delivered_at    timestamptz
);
CREATE INDEX events_due ON events (next_attempt_at) WHERE state = 'waiting';
CREATE INDEX events_lost ON events (seq) WHERE state = 'lost';
CREATE INDEX events_reference ON events (reference);

-- What goes wrong. One row.
CREATE TABLE faults (
    one_row              boolean PRIMARY KEY DEFAULT true CHECK (one_row),
    quiet                boolean NOT NULL DEFAULT false,
    lose_next_event      boolean NOT NULL DEFAULT false,
    repeat_next_event    boolean NOT NULL DEFAULT false,
    fail_next_payout     boolean NOT NULL DEFAULT false,
    overcharge_next_card boolean NOT NULL DEFAULT false
);
INSERT INTO faults DEFAULT VALUES;

-- The crowd's runs, with what its customers were told.
CREATE TABLE crowd_runs (
    seq              bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    id               text        NOT NULL UNIQUE,                -- run_...
    kind             text        NOT NULL CHECK (kind IN ('lunch_rush', 'back_and_forth')),
    state            text        NOT NULL CHECK (state IN ('preparing', 'paying', 'finishing', 'done', 'failed')),
    shop             text,
    people           text[]      NOT NULL DEFAULT '{}',
    started_at       timestamptz NOT NULL,
    first_payment_at timestamptz,
    ended_at         timestamptz,
    error            text,
    payments         int         NOT NULL DEFAULT 0,
    paid             int         NOT NULL DEFAULT 0,
    paid_amount      bigint      NOT NULL DEFAULT 0,
    repeated         int         NOT NULL DEFAULT 0,
    refused          int         NOT NULL DEFAULT 0,
    failed           int         NOT NULL DEFAULT 0,
    given_up         int         NOT NULL DEFAULT 0,
    retries          int         NOT NULL DEFAULT 0,
    balance_before   bigint,                                     -- of the shop, or of the two together
    received         bigint      NOT NULL DEFAULT 0,             -- by how much it has changed
    ledger_final     boolean     NOT NULL DEFAULT false,         -- read after the last payment had its answer
    CHECK ((state IN ('done', 'failed')) = (ended_at IS NOT NULL))
);
CREATE UNIQUE INDEX one_run_at_a_time ON crowd_runs ((true)) WHERE ended_at IS NULL;

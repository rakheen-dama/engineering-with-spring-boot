-- Linked cards and banks. The network's id and the last four digits are all there is to keep: a full number has no column.
CREATE TABLE payment_methods (
    id         text        PRIMARY KEY,
    user_id    text        NOT NULL,
    network_id text        NOT NULL,
    kind       text        NOT NULL CHECK (kind IN ('card', 'bank')),
    brand      text        NOT NULL CHECK (length(brand) <= 40),
    last4      text        NOT NULL CHECK (last4 ~ '^[0-9]{4}$'),
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (user_id, network_id)
);

-- Top-ups and cash-outs are never deleted. The id is also the network's key and reference.
--   next_check_at  when the worker asks next; null once there is nothing left to ask
--   questions      how often a worker has claimed it; names the round that is under way
--   woken          an event came since the last claim
--   network_amount what the network says it took or paid, once it says so
--   heard_at       when the network last knew of it: a payout may be processing for days, and that isn't silence
--   no_outcome     needs a person only because there was no outcome for so long: still asked about, and still settled
CREATE TABLE top_ups (
    id                text        PRIMARY KEY,
    user_id           text        NOT NULL,
    account_id        text        NOT NULL,
    idempotency_key   text        NOT NULL,
    payment_method_id text        NOT NULL REFERENCES payment_methods (id),
    amount            bigint      NOT NULL CHECK (amount BETWEEN 100 AND 1000000),
    status            text        NOT NULL DEFAULT 'pending'
                                  CHECK (status IN ('pending', 'credited', 'declined', 'needs_person')),
    learned_by        text        CHECK (learned_by IN ('event', 'lookup', 'answer')),
    reason_code       text,
    network_id        text,
    network_amount    bigint,
    heard_at          timestamptz,
    no_outcome        boolean     NOT NULL DEFAULT false,
    questions         integer     NOT NULL DEFAULT 0,
    woken             boolean     NOT NULL DEFAULT false,
    next_check_at     timestamptz,
    traceparent       text,
    created_at        timestamptz NOT NULL DEFAULT now(),
    UNIQUE (user_id, idempotency_key)
);
CREATE INDEX top_ups_of_person ON top_ups (user_id, created_at DESC, id DESC);
CREATE INDEX top_ups_due ON top_ups (next_check_at) WHERE next_check_at IS NOT NULL;
CREATE INDEX top_ups_for_a_person ON top_ups (created_at) WHERE status = 'needs_person';

CREATE TABLE cash_outs (
    id                text        PRIMARY KEY,
    user_id           text        NOT NULL,
    account_id        text        NOT NULL,
    idempotency_key   text        NOT NULL,
    payment_method_id text        NOT NULL REFERENCES payment_methods (id),
    amount            bigint      NOT NULL CHECK (amount BETWEEN 1 AND 1000000),
    status            text        NOT NULL DEFAULT 'requested'
                                  CHECK (status IN ('requested', 'on_hold', 'sent', 'unconfirmed', 'paid', 'given_back',
                                                    'returned', 'refused', 'needs_person')),
    learned_by        text        CHECK (learned_by IN ('event', 'lookup', 'answer')),
    reason_code       text,
    network_id        text,
    network_amount    bigint,
    heard_at          timestamptz,
    no_outcome        boolean     NOT NULL DEFAULT false,
    refused_balance   bigint,                  -- what they had, for the same answer to a repeat
    questions         integer     NOT NULL DEFAULT 0,
    woken             boolean     NOT NULL DEFAULT false,
    next_check_at     timestamptz,
    traceparent       text,
    created_at        timestamptz NOT NULL DEFAULT now(),
    UNIQUE (user_id, idempotency_key)
);
CREATE INDEX cash_outs_of_person ON cash_outs (user_id, created_at DESC, id DESC);
CREATE INDEX cash_outs_due ON cash_outs (next_check_at) WHERE next_check_at IS NOT NULL;
CREATE INDEX cash_outs_for_a_person ON cash_outs (created_at) WHERE status = 'needs_person';

-- What happened to a top-up or cash-out, each step once, and the ledger's movement if it moved money.
CREATE TABLE steps (
    reference   text        NOT NULL,
    step        text        NOT NULL,
    movement_id text,
    at          timestamptz NOT NULL DEFAULT clock_timestamp(),
    n           bigint      GENERATED ALWAYS AS IDENTITY,
    PRIMARY KEY (reference, step)
);

-- The network's events, so that one that comes again changes nothing. Kept for funding.webhook.retention.
CREATE TABLE network_events (
    id          text        PRIMARY KEY,
    type        text        NOT NULL,
    reference   text        NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX network_events_by_age ON network_events (received_at);

-- Comparisons with the network and the ledger. The one without an end is under way; there can be one.
CREATE TABLE network_checks (
    id          bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    started_at  timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    result      jsonb
);
CREATE UNIQUE INDEX one_network_check ON network_checks ((true)) WHERE finished_at IS NULL;

-- funding-service: money in (top-ups) and out (cash-outs) through the payment network. It holds no balances:
-- the wallet's ledger does. Its rows say what was asked of the network, and what the network said.

CREATE TABLE top_ups (
    id              uuid        PRIMARY KEY,
    account_id      text        NOT NULL,
    amount          bigint      NOT NULL CHECK (amount > 0),
    card            text        NOT NULL,
    idempotency_key text        UNIQUE,        -- the client's
    request_hash    text        NOT NULL,
    status          text        NOT NULL,      -- PENDING, then CREDITED or FAILED
    charge_id       text,                      -- the network's, once it answered
    attempts        int         NOT NULL DEFAULT 0,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX top_ups_charge ON top_ups (charge_id);
CREATE INDEX top_ups_open ON top_ups (created_at) WHERE status = 'PENDING';

CREATE TABLE payouts (
    id                uuid        PRIMARY KEY,
    account_id        text        NOT NULL,
    amount            bigint      NOT NULL CHECK (amount > 0),
    bank_account      text        NOT NULL,
    idempotency_key   text        UNIQUE,
    request_hash      text        NOT NULL,
    -- REQUESTED, HELD (money held in the wallet), SENT (the network has it), UNKNOWN (no answer: settled later),
    -- then PAID, FAILED (money given back), REJECTED (not enough money), or DISCREPANCY (the books disagree)
    status            text        NOT NULL,
    network_payout_id text,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX payouts_network ON payouts (network_payout_id);
CREATE INDEX payouts_open ON payouts (created_at) WHERE status IN ('SENT', 'UNKNOWN');

-- Every event the network delivered, by its id (episode 8's event-id and charge-id options record them).
CREATE TABLE network_events (
    event_id    text        PRIMARY KEY,
    type        text        NOT NULL,
    object_id   text        NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now()
);

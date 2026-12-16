-- The ledger, in every wallet database (one, or one per shard in episode 12; Shards runs this on each).
-- Money is an integer number of cents, never a float.

-- An account and its cached balance. The balance is a cache of the sum of the account's ledger entries, updated in
-- the same transaction as the entries (LedgerCheck compares the two). A user's account may not go below zero; system
-- accounts (money from the network, payouts in flight, money paid out, what one shard owes another) may.
CREATE TABLE accounts (
    id             text        PRIMARY KEY,
    user_id        text,
    kind           text        NOT NULL CHECK (kind IN ('USER', 'SYSTEM')),
    -- Episode 10: a hot account's sub-accounts. Their balances add up to the account's; each takes its own row lock.
    parent_id      text        REFERENCES accounts (id),
    hot            boolean     NOT NULL DEFAULT false,
    allow_negative boolean     NOT NULL DEFAULT false,
    frozen         boolean     NOT NULL DEFAULT false,      -- takes no credits (episode 12's compensation)
    currency       char(3)     NOT NULL DEFAULT 'USD',
    balance        bigint      NOT NULL DEFAULT 0,
    version        bigint      NOT NULL DEFAULT 0,
    created_at     timestamptz NOT NULL DEFAULT now(),
    -- A last line of defence. It doesn't catch a lost update: a write of a wrong but positive balance passes it.
    CONSTRAINT no_overdraft CHECK (allow_negative OR balance >= 0)
);
CREATE INDEX accounts_children ON accounts (parent_id) WHERE parent_id IS NOT NULL;
CREATE UNIQUE INDEX one_account_per_user ON accounts (user_id) WHERE kind = 'USER' AND parent_id IS NULL;

-- One row per movement of money: a transfer, a top-up credit, a payout's hold, settlement or reversal, one shard's
-- half of a cross-shard transfer. The idempotency key's UNIQUE constraint is what stops a retry posting twice
-- (episode 5); a request hash tells a retry from a different request reusing the key.
CREATE TABLE transactions (
    id              uuid        PRIMARY KEY,
    kind            text        NOT NULL,
    from_account    text        NOT NULL,     -- the accounts the caller named (a hot account, not its sub-account)
    to_account      text        NOT NULL,
    amount          bigint      NOT NULL CHECK (amount > 0),
    status          text        NOT NULL,     -- COMPLETED; a cross-shard transfer is PENDING until delivered
    idempotency_key text        UNIQUE,
    request_hash    text,
    reference       text,                     -- funding-service's top-up or payout id
    created_at      timestamptz NOT NULL DEFAULT now()
);
-- A payout ends once: settled (paid) or reversed (failed), never both (episode 9).
CREATE UNIQUE INDEX one_outcome_per_payout ON transactions (reference) WHERE kind IN ('PAYOUT_SETTLE', 'PAYOUT_REVERSE');

-- Double entry: every transaction's entries sum to zero. Entries are only ever inserted: this service's own user
-- may not change or delete one (the REVOKE below), so history can't be rewritten by a bug.
CREATE TABLE ledger_entries (
    id             bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    transaction_id uuid        NOT NULL REFERENCES transactions (id),
    account_id     text        NOT NULL REFERENCES accounts (id),
    direction      text        NOT NULL CHECK (direction IN ('DEBIT', 'CREDIT')),
    amount         bigint      NOT NULL CHECK (amount > 0),
    -- One sign convention for every account (a credit adds to its balance), so sums are plain sums.
    signed_amount  bigint      GENERATED ALWAYS AS (CASE direction WHEN 'CREDIT' THEN amount ELSE -amount END) STORED,
    created_at     timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ledger_entries_account ON ledger_entries (account_id);
CREATE INDEX ledger_entries_transaction ON ledger_entries (transaction_id);
REVOKE UPDATE, DELETE, TRUNCATE ON ledger_entries FROM CURRENT_USER;

-- Episode 10's async-balance option: entries on a hot account whose balance nobody checks are written now and added
-- to its cached balance later, in batches (BalanceApplier). Until then they wait here. No foreign key to the entry:
-- Postgres checks one by locking the referenced row (FOR KEY SHARE), which needs UPDATE on ledger_entries, revoked above.
CREATE TABLE pending_postings (
    entry_id   bigint PRIMARY KEY,
    account_id text   NOT NULL REFERENCES accounts (id),
    delta      bigint NOT NULL
);
CREATE INDEX pending_postings_account ON pending_postings (account_id);

-- Completed transactions on their way to Kafka (notifications), written in the same transaction (episode 6).
CREATE TABLE outbox (
    id          bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    topic       text        NOT NULL,
    key         text        NOT NULL,
    payload     text        NOT NULL,
    traceparent text,
    created_at  timestamptz NOT NULL DEFAULT now(),
    sent_at     timestamptz
);
CREATE INDEX outbox_unsent ON outbox (id) WHERE sent_at IS NULL;

-- Episode 12's saga: a cross-shard transfer as this (the payer's) shard sees it, and the transfers this shard has
-- received (its primary key makes a second delivery a no-op).
CREATE TABLE shard_transfers (
    transfer_id  uuid        PRIMARY KEY REFERENCES transactions (id),
    from_account text        NOT NULL,
    to_account   text        NOT NULL,
    to_shard     int         NOT NULL,
    amount       bigint      NOT NULL,
    status       text        NOT NULL,     -- DEBITED, then DELIVERED or REVERSED
    traceparent  text,
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX shard_transfers_open ON shard_transfers (created_at) WHERE status = 'DEBITED';

CREATE TABLE shard_transfers_in (
    transfer_id uuid        PRIMARY KEY,
    from_shard  int         NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now()
);

-- Episode 12's two-phase commit: the coordinator's decision, written once every shard has prepared (shard 0's copy).
CREATE TABLE two_phase_log (
    gid        text        PRIMARY KEY,
    decision   text        NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);

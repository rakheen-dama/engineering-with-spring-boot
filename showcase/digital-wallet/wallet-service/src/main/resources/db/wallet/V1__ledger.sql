-- The ledger. Money is a whole number of cents. These tables belong to wallet_owner, who runs the migrations; the
-- service works as wallet and has the rights granted at the end of this file, no more.

-- Whose money it is: a person, a shop, or the wallet itself. One account per person. Nothing here changes when money
-- moves, so no movement locks these rows.
CREATE TABLE accounts (
    id         text        PRIMARY KEY,            -- acc_..., or sys:... for the wallet's own. Opaque to everyone else
    kind       text        NOT NULL CHECK (kind IN ('person', 'shop', 'wallet')),
    user_id    text        UNIQUE,                 -- usr_...: who may act for it. Never shown to anyone else
    handle     text        UNIQUE CHECK (handle ~ '^[a-z0-9-]{3,30}$'),
    name       text        NOT NULL,
    parts      smallint    NOT NULL CHECK (parts BETWEEN 1 AND 64),
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK ((kind = 'wallet') = (user_id IS NULL) AND (kind = 'wallet') = (handle IS NULL))
);
CREATE INDEX accounts_newest ON accounts (created_at DESC, id DESC) WHERE kind <> 'wallet';

-- How much each holds: the sum of its entries, kept up to date with them. These are the rows a movement locks. A
-- person has one; an account everyone pays has eight, so eight payments into it don't wait for each other. Its balance
-- is the sum of its parts.
CREATE TABLE balances (
    account_id text     NOT NULL REFERENCES accounts (id),
    part       smallint NOT NULL,
    amount     bigint   NOT NULL DEFAULT 0,
    PRIMARY KEY (account_id, part),
    -- The service checks before it takes; this holds even if it is wrong. The wallet's own accounts may: they are the
    -- other side of the outside world.
    CONSTRAINT nobody_below_zero CHECK (amount >= 0 OR account_id LIKE 'sys:%')
) WITH (fillfactor = 70);                          -- room to update a row in place

-- One row per movement of money. No foreign key from its account columns: checking one takes a share lock on the
-- account's row, and a café that everyone pays would have one busy row again.
CREATE TABLE movements (
    id              text        PRIMARY KEY,       -- mv_...
    kind            text        NOT NULL CHECK (kind IN ('transfer', 'top_up', 'cash_out_hold', 'cash_out_paid',
                                                         'cash_out_given_back', 'cash_out_returned')),
    from_account    text        NOT NULL,
    to_account      text        NOT NULL,
    owner_account   text        NOT NULL,          -- whose it is: who was paid, or who topped up or cashed out. The one to tell
    amount          bigint      NOT NULL CHECK (amount > 0),
    note            text,
    reference       text,                          -- funding-service's top-up or cash-out
    key_owner       text        NOT NULL,          -- who sent the request: a user, or funding-service
    idempotency_key text        NOT NULL,
    request_hash    text        NOT NULL,          -- tells the same request from another one under the same key
    created_at      timestamptz NOT NULL DEFAULT now(),
    CHECK (from_account <> to_account),
    CHECK ((kind = 'transfer') = (reference IS NULL)),
    -- A key belongs to who sent it: nobody can use up another's, the wallet's own top-up credits included.
    CONSTRAINT one_movement_per_key UNIQUE (key_owner, idempotency_key)
);
-- Each step of a top-up or cash-out happens once, whatever the key; and a cash-out ends once: paid or given back.
CREATE UNIQUE INDEX one_top_up  ON movements (reference) WHERE kind = 'top_up';
CREATE UNIQUE INDEX one_hold    ON movements (reference) WHERE kind = 'cash_out_hold';
CREATE UNIQUE INDEX one_outcome ON movements (reference) WHERE kind IN ('cash_out_paid', 'cash_out_given_back');
CREATE UNIQUE INDEX one_return  ON movements (reference) WHERE kind = 'cash_out_returned';
-- Somebody's activity: what is theirs, and what they paid others; newest first.
CREATE INDEX movements_owner ON movements (owner_account, created_at DESC, id DESC);
CREATE INDEX movements_paid ON movements (from_account, created_at DESC, id DESC) WHERE kind = 'transfer';

-- Double entry: what each movement took from (below zero) and gave to (above) each balance.
CREATE TABLE entries (
    movement_id text     NOT NULL REFERENCES movements (id),
    account_id  text     NOT NULL,
    part        smallint NOT NULL,
    amount      bigint   NOT NULL CHECK (amount <> 0),
    PRIMARY KEY (movement_id, account_id, part),
    FOREIGN KEY (account_id, part) REFERENCES balances (account_id, part)
);

-- Checked at commit, because a movement and its entries are written one after the other: it has entries, and they cancel
-- out. An entry is checked too, so that a finished movement can't be given one more.
CREATE FUNCTION movement_adds_up() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    movement text;
    total    numeric;
BEGIN
    IF TG_TABLE_NAME = 'movements' THEN
        movement := NEW.id;
    ELSE
        movement := NEW.movement_id;
    END IF;
    SELECT sum(amount) INTO total FROM entries WHERE movement_id = movement;
    IF total IS DISTINCT FROM 0 THEN
        RAISE EXCEPTION 'the entries of movement % don''t cancel out (%)', movement, coalesce(total::text, 'none')
            USING ERRCODE = 'check_violation', CONSTRAINT = 'movement_adds_up';
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER movement_adds_up AFTER INSERT ON movements
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION movement_adds_up();
CREATE CONSTRAINT TRIGGER movement_adds_up AFTER INSERT ON entries
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION movement_adds_up();

-- The order of a cash-out's steps: only what is on hold is paid or given back, only what was paid comes back from the
-- bank, and it is the same amount of the same account.
CREATE FUNCTION cash_out_step_follows() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    returned boolean := NEW.kind = 'cash_out_returned';
BEGIN
    PERFORM FROM movements
    WHERE reference = NEW.reference AND owner_account = NEW.owner_account AND amount = NEW.amount
      AND kind = CASE WHEN returned THEN 'cash_out_paid' ELSE 'cash_out_hold' END;
    IF NOT FOUND THEN
        RAISE EXCEPTION '% of % without the step before it', NEW.kind, NEW.reference
            USING ERRCODE = 'check_violation',
                  CONSTRAINT = CASE WHEN returned THEN 'return_needs_payout' ELSE 'outcome_needs_hold' END;
    END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER cash_out_step_follows AFTER INSERT ON movements FOR EACH ROW
    WHEN (NEW.kind IN ('cash_out_paid', 'cash_out_given_back', 'cash_out_returned'))
    EXECUTE FUNCTION cash_out_step_follows();

-- Events on their way to Kafka, written with the movement (contracts/events.md).
CREATE TABLE outbox (
    id          bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    message_key text        NOT NULL,
    payload     text        NOT NULL,
    traceparent text,
    created_at  timestamptz NOT NULL DEFAULT now(),
    sent_at     timestamptz
);
CREATE INDEX outbox_waiting ON outbox (id) WHERE sent_at IS NULL;
CREATE INDEX outbox_sent ON outbox (sent_at) WHERE sent_at IS NOT NULL;

-- What each check of the books found.
CREATE TABLE ledger_checks (
    id          bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    started_at  timestamptz NOT NULL,
    finished_at timestamptz NOT NULL,
    adds_up     boolean     NOT NULL,
    result      jsonb       NOT NULL               -- LedgerCheck in contracts/openapi/public-api.yaml, without its id and times
);

-- The wallet's own side of everything that comes from or goes to the outside world.
INSERT INTO accounts (id, kind, name, parts) VALUES
    ('sys:funding',  'wallet', 'Money from cards', 8),        -- below zero: what came in
    ('sys:on-hold',  'wallet', 'On hold for cash-outs', 8),
    ('sys:paid-out', 'wallet', 'Paid out to banks', 8);
INSERT INTO balances (account_id, part)
SELECT id, part FROM accounts, generate_series(1, parts) AS part;

GRANT USAGE ON SCHEMA public TO wallet;
GRANT SELECT, INSERT ON accounts, movements, entries TO wallet;     -- what has happened can't be changed or deleted
GRANT SELECT, INSERT, UPDATE ON balances TO wallet;
GRANT SELECT, INSERT, UPDATE, DELETE ON outbox TO wallet;
GRANT SELECT, INSERT, DELETE ON ledger_checks TO wallet;

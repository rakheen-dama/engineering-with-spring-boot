-- Episode 10: the ledger. Double-entry: every movement of money is a journal of entries that sum to zero (debits
-- positive, credits negative). Accounts, per merchant and currency:
--   network_receivable  (clearing) the network owes us for an approved charge, until it settles
--   merchant_payable    what we owe the merchant: its balance
--   settlement_cash     what the network has settled to us
-- A charge books  network_receivable +a / merchant_payable -a;  its settlement line books
-- settlement_cash +a / network_receivable -a. A settled charge's receivable nets to zero; one that doesn't is money
-- stuck somewhere, found by a SUM.
CREATE TABLE journals (
    id          bigserial PRIMARY KEY,
    kind        text NOT NULL,                 -- charge | settlement
    reference   text NOT NULL,                 -- the transaction (the network's reference)
    merchant_id text,
    currency    text NOT NULL,
    posted_at   timestamptz NOT NULL DEFAULT now(),
    UNIQUE (kind, reference)                   -- posting twice (a change delivered again) adds nothing
);

CREATE TABLE entries (
    id          bigserial PRIMARY KEY,
    journal_id  bigint NOT NULL REFERENCES journals,
    account     text NOT NULL,
    merchant_id text,
    currency    text NOT NULL,
    reference   text NOT NULL,
    amount      bigint NOT NULL CHECK (amount <> 0)
);
CREATE INDEX entries_account_reference ON entries (account, reference);
CREATE INDEX entries_merchant ON entries (merchant_id, account);

-- A journal must balance: checked at commit (deferred), after all of its entries are in.
CREATE FUNCTION journal_balances() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (SELECT coalesce(sum(amount), 0) FROM entries WHERE journal_id = NEW.journal_id) <> 0 THEN
        RAISE EXCEPTION 'journal % does not balance', NEW.journal_id;
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER entries_balance AFTER INSERT ON entries DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION journal_balances();

-- And a journal must have entries: an empty one would pass the check above and, holding its (kind, reference), stop
-- the real posting forever (ON CONFLICT DO NOTHING).
CREATE FUNCTION journal_has_entries() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM entries WHERE journal_id = NEW.id) THEN
        RAISE EXCEPTION 'journal % has no entries', NEW.id;
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER journals_have_entries AFTER INSERT ON journals DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION journal_has_entries();

-- Append-only: a mistake is corrected by another journal, never by changing one.
CREATE FUNCTION append_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% is append-only: % refused', TG_TABLE_NAME, TG_OP;
END $$;
CREATE TRIGGER journals_append_only BEFORE UPDATE OR DELETE ON journals FOR EACH ROW EXECUTE FUNCTION append_only();
CREATE TRIGGER entries_append_only BEFORE UPDATE OR DELETE ON entries FOR EACH ROW EXECUTE FUNCTION append_only();

-- Episode 10's ❌ option: one running balance per merchant, updated in place.
CREATE TABLE merchant_balances (
    merchant_id text NOT NULL,
    currency    text NOT NULL,
    available   bigint NOT NULL,
    PRIMARY KEY (merchant_id, currency)
);

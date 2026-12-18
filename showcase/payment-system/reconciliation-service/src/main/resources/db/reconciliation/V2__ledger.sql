-- The double-entry ledger. Every movement of money is a journal whose entries sum to zero (debits positive, credits
-- negative). A charge books network_receivable +a, merchant_payable -a; its settlement line settlement_cash +a,
-- network_receivable -a. So a charge the network has paid nets to zero in network_receivable, and one that doesn't is
-- money stuck somewhere.
CREATE TABLE journals (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    kind        text NOT NULL CHECK (kind IN ('charge', 'settlement')),
    reference   text NOT NULL,
    merchant_id text,
    currency    text NOT NULL,
    posted_at   timestamptz NOT NULL DEFAULT now(),
    UNIQUE (kind, reference),                          -- one journal per event, however often it is delivered
    UNIQUE (id, currency)
);
CREATE INDEX journals_reference ON journals (reference);

CREATE TABLE entries (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    journal_id  bigint NOT NULL,
    account     text NOT NULL CHECK (account IN ('network_receivable', 'merchant_payable', 'settlement_cash')),
    merchant_id text,
    reference   text NOT NULL,
    currency    text NOT NULL,
    amount      bigint NOT NULL CHECK (amount <> 0),
    FOREIGN KEY (journal_id, currency) REFERENCES journals (id, currency)      -- a journal has one currency
);
CREATE INDEX entries_journal ON entries (journal_id);
CREATE INDEX entries_account_reference ON entries (account, reference);
CREATE INDEX entries_payable ON entries (merchant_id) INCLUDE (currency, amount) WHERE account = 'merchant_payable';

-- Checked when the transaction commits, with every entry in: the sum is zero, and there are entries at all (an empty
-- journal would keep the real one out by holding its (kind, reference)).
CREATE FUNCTION journal_balances() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    journal bigint := CASE TG_TABLE_NAME WHEN 'journals' THEN (to_jsonb(NEW) ->> 'id')::bigint
                                         ELSE (to_jsonb(NEW) ->> 'journal_id')::bigint END;
    total   numeric;
BEGIN
    SELECT sum(amount) INTO total FROM entries WHERE journal_id = journal;
    IF total IS NULL THEN
        RAISE EXCEPTION 'journal % has no entries', journal USING ERRCODE = 'check_violation';
    ELSIF total <> 0 THEN
        RAISE EXCEPTION 'journal % does not balance', journal USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER entries_balance AFTER INSERT ON entries DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION journal_balances();
CREATE CONSTRAINT TRIGGER journals_balance AFTER INSERT ON journals DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION journal_balances();

-- Append-only: a mistake is corrected by another journal.
CREATE TRIGGER journals_append_only BEFORE UPDATE OR DELETE OR TRUNCATE ON journals
    FOR EACH STATEMENT EXECUTE FUNCTION append_only();
CREATE TRIGGER entries_append_only BEFORE UPDATE OR DELETE OR TRUNCATE ON entries
    FOR EACH STATEMENT EXECUTE FUNCTION append_only();
REVOKE UPDATE, DELETE, TRUNCATE ON entries FROM CURRENT_USER;
-- UPDATE stays on journals: the foreign key's check locks the journal's row (FOR KEY SHARE), which needs it.
REVOKE DELETE, TRUNCATE ON journals FROM CURRENT_USER;
